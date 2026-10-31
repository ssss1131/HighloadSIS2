package com.ssss.catalog.server.model;

public record Product(
        String id,
        String name,
        String description,
        String category,
        long priceCents,
        int stock
) {
}
