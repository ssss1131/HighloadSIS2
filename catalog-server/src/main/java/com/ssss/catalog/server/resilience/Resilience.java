package com.ssss.catalog.server.resilience;

import io.github.resilience4j.bulkhead.Bulkhead;
import io.github.resilience4j.bulkhead.BulkheadConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;

import java.time.Duration;

/**
 * Resilience patterns used by the server.
 * <ul>
 *   <li>Circuit breakers for the optional dependencies (Redis, Kafka): when one of them is down,
 *       requests stop waiting for its timeouts and go on without it.</li>
 *   <li>Bulkhead for the database: limits how many requests use the DB at the same time. Extra requests
 *       get UNAVAILABLE / 503 quickly (the client retries) instead of piling up in the connection pool queue.</li>
 * </ul>
 */
public final class Resilience {
    private Resilience() {
    }

    public static CircuitBreaker circuitBreaker(String name) {
        CircuitBreakerConfig config = CircuitBreakerConfig.custom()
                .slidingWindowSize(20)                           // look at the last 20 calls
                .minimumNumberOfCalls(10)
                .failureRateThreshold(50)                        // >= 50% failed -> OPEN
                .slowCallDurationThreshold(Duration.ofMillis(300))
                .slowCallRateThreshold(80)                       // >= 80% slower than 300 ms -> OPEN too
                .waitDurationInOpenState(Duration.ofSeconds(10)) // after 10 s let a few test calls through
                .permittedNumberOfCallsInHalfOpenState(3)
                .build();
        CircuitBreaker breaker = CircuitBreaker.of(name, config);
        breaker.getEventPublisher().onStateTransition(e ->
                System.out.printf("Circuit breaker '%s': %s%n", name, e.getStateTransition()));
        return breaker;
    }

    public static Bulkhead bulkhead(String name, int maxConcurrentCalls) {
        BulkheadConfig config = BulkheadConfig.custom()
                .maxConcurrentCalls(maxConcurrentCalls)
                .maxWaitDuration(Duration.ofMillis(200))
                .build();
        return Bulkhead.of(name, config);
    }
}
