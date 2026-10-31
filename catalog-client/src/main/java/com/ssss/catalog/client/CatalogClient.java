package com.ssss.catalog.client;

import com.ssss.catalog.client.model.NewProduct;
import com.ssss.catalog.client.model.Product;

import java.util.List;
import java.util.UUID;

public interface CatalogClient extends AutoCloseable {
    String protocol();

    Product getProduct(String id);

    List<Product> listProducts(String category, int page, int pageSize);

    Product createProduct(String idempotencyKey, NewProduct product);

    default Product createProduct(NewProduct product) {
        return createProduct(UUID.randomUUID().toString(), product);
    }

    void setSimulatedFault(String fault);

    int retryCount();

    PayloadMeter payloadMeter();

    @Override
    void close();
}
