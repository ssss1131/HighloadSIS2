package com.ssss.catalog.server.service;

import com.ssss.catalog.server.events.EventPublisher;
import com.ssss.catalog.server.events.ProductCreatedEvent;
import com.ssss.catalog.server.exception.NotFoundException;
import com.ssss.catalog.server.exception.UnavailableException;
import com.ssss.catalog.server.exception.ValidationException;
import com.ssss.catalog.server.model.NewProduct;
import com.ssss.catalog.server.model.Product;
import com.ssss.catalog.server.model.ProductPage;
import com.ssss.catalog.server.repository.PageToken;
import com.ssss.catalog.server.repository.ProductCache;
import com.ssss.catalog.server.repository.ProductRepository;
import io.github.resilience4j.bulkhead.Bulkhead;
import io.github.resilience4j.bulkhead.BulkheadFullException;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

public class CatalogService {
    private static final int DEFAULT_PAGE_SIZE = 20;
    private static final int MAX_PAGE_SIZE = 100;

    private final ProductRepository repository;
    private final ProductCache cache;
    private final EventPublisher events; // null when Kafka is not configured
    private final Bulkhead dbBulkhead;
    private final boolean chaosEnabled;

    public CatalogService(ProductRepository repository, ProductCache cache, EventPublisher events,
                          Bulkhead dbBulkhead, boolean chaosEnabled) {
        this.repository = repository;
        this.cache = cache;
        this.events = events;
        this.dbBulkhead = dbBulkhead;
        this.chaosEnabled = chaosEnabled;
    }

    public Product getProduct(String id) {
        if (id == null || id.isBlank()) {
            throw new ValidationException("id is required");
        }
        Optional<Product> cached = cache.getProduct(id);
        if (cached.isPresent()) {
            return cached.get();
        }
        // replica first; if the product is not there (e.g. created a few ms ago and not replicated yet), ask the primary
        Product product = db(() -> repository.findById(id)
                .or(() -> repository.findByIdOnPrimary(id)))
                .orElseThrow(() -> new NotFoundException("Product " + id + " not found"));
        cache.putProduct(product);
        return product;
    }

    public ProductPage listProducts(String category, int page, int pageSize, String pageToken) {
        int size = pageSize <= 0 ? DEFAULT_PAGE_SIZE : Math.min(pageSize, MAX_PAGE_SIZE);
        String c = category == null ? "" : category;
        boolean firstPage = (pageToken == null || pageToken.isEmpty()) && page <= 0;
        if (firstPage) {
            // first pages are requested most often -> cached for 30 s (invalidated by Kafka events)
            Optional<ProductPage> cached = cache.getFirstPage(c, size);
            if (cached.isPresent()) {
                return cached.get();
            }
        }
        List<Product> products = db(() -> pageToken == null || pageToken.isEmpty()
                ? repository.findByCategory(c, Math.max(page, 0), size)
                : repository.findByCategoryAfter(c, PageToken.parse(pageToken), size));
        String next = products.size() == size ? PageToken.of(products.get(size - 1)) : "";
        ProductPage result = new ProductPage(products, next);
        if (firstPage) {
            cache.putFirstPage(c, size, result);
        }
        return result;
    }

    public Product createProduct(String idempotencyKey, NewProduct newProduct, SimulatedFault fault) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new ValidationException("Idempotency key is required");
        }
        validate(newProduct);
        if (!chaosEnabled) {
            fault = SimulatedFault.NONE;
        }
        sleep(fault.delayMs());

        ProductRepository.CreateResult result =
                db(() -> repository.createIdempotent(idempotencyKey, newProduct.toString(), newProduct));
        if (result.created() && events != null) {
            // async: cache invalidation and statistics happen in the Kafka consumer, not in this request
            events.publish(new ProductCreatedEvent(result.product().id(), result.product().category(),
                    System.currentTimeMillis()));
        }

        if (fault.failAfterCommit() && result.created()) {
            throw new UnavailableException("simulated failure after commit (response lost)");
        }
        return result.product();
    }

    /** Bulkhead: at most N requests use the DB at the same time, the rest fail fast with UNAVAILABLE. */
    private <T> T db(Supplier<T> call) {
        try {
            return dbBulkhead.executeSupplier(call);
        } catch (BulkheadFullException e) {
            throw new UnavailableException("server is busy (database bulkhead is full), retry later");
        }
    }

    public Map<String, Object> stats() {
        return Map.of("dbBulkheadAvailable", dbBulkhead.getMetrics().getAvailableConcurrentCalls());
    }

    private static void validate(NewProduct p) {
        if (p.name() == null || p.name().isBlank()) {
            throw new ValidationException("name is required");
        }
        if (p.category() == null || p.category().isBlank()) {
            throw new ValidationException("category is required");
        }
        if (p.priceCents() <= 0) {
            throw new ValidationException("price must be positive");
        }
        if (p.stock() < 0) {
            throw new ValidationException("stock must not be negative");
        }
    }

    private static void sleep(long ms) {
        if (ms <= 0) {
            return;
        }
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
