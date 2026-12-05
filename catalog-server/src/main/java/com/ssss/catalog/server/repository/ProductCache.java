package com.ssss.catalog.server.repository;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ssss.catalog.server.model.Product;
import com.ssss.catalog.server.model.ProductPage;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import redis.clients.jedis.Jedis;
import redis.clients.jedis.JedisPool;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;

/**
 * Redis cache (cache-aside).
 * <ul>
 *   <li>product by id, TTL 5 min (SIS #2)</li>
 *   <li>first page of a category, TTL 30 s (SIS #4). The key contains a "version" of the category.
 *       When a product is created, the Kafka consumer increments the version, so the old page
 *       is not used any more (and expires by TTL).</li>
 * </ul>
 * Every Redis call goes through a circuit breaker: if Redis is down, the cache is skipped at once
 * instead of waiting for the Redis timeout on every request.
 */
public class ProductCache {
    private static final int PRODUCT_TTL_SECONDS = 300;
    private static final int LIST_TTL_SECONDS = 30;

    private final JedisPool pool;
    private final boolean enabled;
    private final CircuitBreaker breaker;
    private final ObjectMapper mapper = new ObjectMapper();

    private final AtomicLong productHits = new AtomicLong();
    private final AtomicLong productMisses = new AtomicLong();
    private final AtomicLong listHits = new AtomicLong();
    private final AtomicLong listMisses = new AtomicLong();

    public ProductCache(JedisPool pool, boolean enabled, CircuitBreaker breaker) {
        this.pool = pool;
        this.enabled = enabled;
        this.breaker = breaker;
    }

    public Optional<Product> getProduct(String id) {
        Optional<Product> result = call(jedis -> read(jedis.get("product:" + id), Product.class));
        (result.isPresent() ? productHits : productMisses).incrementAndGet();
        return result;
    }

    public void putProduct(Product product) {
        call(jedis -> jedis.setex("product:" + product.id(), PRODUCT_TTL_SECONDS, write(product)));
    }

    public Optional<ProductPage> getFirstPage(String category, int size) {
        Optional<ProductPage> result = call(jedis -> read(jedis.get(listKey(jedis, category, size)), ProductPage.class));
        (result.isPresent() ? listHits : listMisses).incrementAndGet();
        return result;
    }

    public void putFirstPage(String category, int size, ProductPage page) {
        call(jedis -> jedis.setex(listKey(jedis, category, size), LIST_TTL_SECONDS, write(page)));
    }

    /** Called by the Kafka consumer when a product is created: cached pages of this category become outdated. */
    public void invalidateCategory(String category) {
        call(jedis -> {
            jedis.incr("listver:" + category);
            jedis.incr("listver:"); // the list of all products changed too
            return null;
        });
    }

    /** Called by the Kafka consumer: number of products created per category (async statistics). */
    public void countCreated(String category) {
        call(jedis -> jedis.hincrBy("stats:created", category, 1));
    }

    public Map<String, Object> stats() {
        return Map.of(
                "productHits", productHits.get(), "productMisses", productMisses.get(),
                "listHits", listHits.get(), "listMisses", listMisses.get(),
                "circuitBreaker", breaker.getState().toString());
    }

    private String listKey(Jedis jedis, String category, int size) {
        String version = jedis.get("listver:" + category);
        return "list:" + category + ":v" + (version == null ? "0" : version) + ":" + size;
    }

    /** Runs a Redis call through the circuit breaker; any problem means "no cache" (empty result). */
    private <T> Optional<T> call(Function<Jedis, T> action) {
        if (!enabled) {
            return Optional.empty();
        }
        try {
            return Optional.ofNullable(breaker.executeSupplier(() -> {
                try (Jedis jedis = pool.getResource()) {
                    return action.apply(jedis);
                }
            }));
        } catch (Exception e) {
            // Redis error or the circuit breaker is OPEN: the cache is optional, go to the DB
            return Optional.empty();
        }
    }

    private <T> T read(String json, Class<T> type) {
        try {
            return json == null ? null : mapper.readValue(json, type);
        } catch (Exception e) {
            return null;
        }
    }

    private String write(Object value) {
        try {
            return mapper.writeValueAsString(value);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
