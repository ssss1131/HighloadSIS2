package com.ssss.catalog.client;

import java.time.Duration;

public record RetryPolicy(int maxAttempts, Duration timeout, Duration initialBackoff) {
    public static RetryPolicy defaults() {
        return new RetryPolicy(3, Duration.ofSeconds(2), Duration.ofMillis(100));
    }
}
