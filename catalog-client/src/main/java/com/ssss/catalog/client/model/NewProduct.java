package com.ssss.catalog.client.model;

public record NewProduct(
        String name,
        String description,
        String category,
        long priceCents,
        int stock
) {
}
