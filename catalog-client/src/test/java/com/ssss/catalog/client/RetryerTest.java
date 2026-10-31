package com.ssss.catalog.client;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class RetryerTest {
    private final Retryer retryer = new Retryer("test",
            new RetryPolicy(3, Duration.ofSeconds(1), Duration.ofMillis(1)),
            e -> e instanceof IllegalStateException);

    @Test
    void retriesUntilSuccess() {
        AtomicInteger attempts = new AtomicInteger();

        String result = retryer.call("op", () -> {
            if (attempts.incrementAndGet() < 3) {
                throw new IllegalStateException("temporary");
            }
            return "ok";
        });

        assertEquals("ok", result);
        assertEquals(2, retryer.retryCount());
    }

    @Test
    void doesNotRetryPermanentError() {
        AtomicInteger attempts = new AtomicInteger();

        assertThrows(IllegalArgumentException.class, () -> retryer.call("op", () -> {
            attempts.incrementAndGet();
            throw new IllegalArgumentException("bad request");
        }));
        assertEquals(1, attempts.get());
    }

    @Test
    void givesUpAfterMaxAttempts() {
        AtomicInteger attempts = new AtomicInteger();

        assertThrows(IllegalStateException.class, () -> retryer.call("op", () -> {
            attempts.incrementAndGet();
            throw new IllegalStateException("still down");
        }));
        assertEquals(3, attempts.get());
    }
}
