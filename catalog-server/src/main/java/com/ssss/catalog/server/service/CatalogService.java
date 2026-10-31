package com.ssss.catalog.server.service;

import com.ssss.catalog.server.exception.NotFoundException;
import com.ssss.catalog.server.exception.UnavailableException;
import com.ssss.catalog.server.exception.ValidationException;
import com.ssss.catalog.server.model.NewProduct;
import com.ssss.catalog.server.model.Product;
import com.ssss.catalog.server.repository.ProductCache;
import com.ssss.catalog.server.repository.ProductRepository;

import java.util.List;
import java.util.Optional;

public class CatalogService {
    private static final int DEFAULT_PAGE_SIZE = 20;
    private static final int MAX_PAGE_SIZE = 100;

    private final ProductRepository repository;
    private final ProductCache cache;
    private final boolean chaosEnabled;

    public CatalogService(ProductRepository repository, ProductCache cache, boolean chaosEnabled) {
        this.repository = repository;
        this.cache = cache;
        this.chaosEnabled = chaosEnabled;
    }

    public Product getProduct(String id) {
        if (id == null || id.isBlank()) {
            throw new ValidationException("id is required");
        }
        Optional<Product> cached = cache.get(id);
        if (cached.isPresent()) {
            return cached.get();
        }
        Product product = repository.findById(id)
                .orElseThrow(() -> new NotFoundException("Product " + id + " not found"));
        cache.put(product);
        return product;
    }

    public List<Product> listProducts(String category, int page, int pageSize) {
        int size = pageSize <= 0 ? DEFAULT_PAGE_SIZE : Math.min(pageSize, MAX_PAGE_SIZE);
        return repository.findByCategory(category == null ? "" : category, Math.max(page, 0), size);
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
                repository.createIdempotent(idempotencyKey, newProduct.toString(), newProduct);

        if (fault.failAfterCommit() && result.created()) {
            throw new UnavailableException("simulated failure after commit (response lost)");
        }
        return result.product();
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
