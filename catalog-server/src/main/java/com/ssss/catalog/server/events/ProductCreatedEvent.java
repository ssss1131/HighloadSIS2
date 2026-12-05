package com.ssss.catalog.server.events;

/** Sent to Kafka (topic "product-events") after a product is created. */
public record ProductCreatedEvent(String productId, String category, long createdAtMillis) {
}
