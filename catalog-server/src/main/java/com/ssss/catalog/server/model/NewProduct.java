package com.ssss.catalog.server.model;

public record NewProduct(
        String name,
        String description,
        String category,
        long priceCents,
        int stock
) {
    public NewProduct {
        description = description == null ? "" : description;
    }
}
