package com.ssss.catalog.client.model;

public record Product(
        String id,
        String name,
        String description,
        String category,
        long priceCents,
        int stock
) {
}
