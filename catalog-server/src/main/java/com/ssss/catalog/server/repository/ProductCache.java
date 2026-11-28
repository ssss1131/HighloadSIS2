package com.ssss.catalog.server.repository;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ssss.catalog.server.model.Product;
import redis.clients.jedis.Jedis;
import redis.clients.jedis.JedisPool;
import redis.clients.jedis.exceptions.JedisException;

import java.util.Optional;

public class ProductCache {
    private static final int TTL_SECONDS = 300;

    private final JedisPool pool;
    private final boolean enabled;
    private final ObjectMapper mapper = new ObjectMapper();

    public ProductCache(JedisPool pool, boolean enabled) {
        this.pool = pool;
        this.enabled = enabled;
    }

    public Optional<Product> get(String id) {
        if (!enabled) {
            return Optional.empty();
        }
        try (Jedis jedis = pool.getResource()) {
            String json = jedis.get(key(id));
            return json == null ? Optional.empty() : Optional.of(mapper.readValue(json, Product.class));
        } catch (JedisException | JsonProcessingException e) {
            return Optional.empty();
        }
    }

    public void put(Product product) {
        if (!enabled) {
            return;
        }
        try (Jedis jedis = pool.getResource()) {
            jedis.setex(key(product.id()), TTL_SECONDS, mapper.writeValueAsString(product));
        } catch (JedisException | JsonProcessingException e) {
            // cache is optional, ignore
        }
    }

    private static String key(String id) {
        return "product:" + id;
    }
}
