package com.ssss.catalog.client;

import java.util.concurrent.Callable;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Predicate;

public class Retryer {
    private final String name;
    private final RetryPolicy policy;
    private final Predicate<Exception> isRetryable;
    private int retryCount = 0;

    public Retryer(String name, RetryPolicy policy, Predicate<Exception> isRetryable) {
        this.name = name;
        this.policy = policy;
        this.isRetryable = isRetryable;
    }

    public <T> T call(String operation, Callable<T> action) {
        long backoffMs = policy.initialBackoff().toMillis();

        for (int attempt = 1; ; attempt++) {
            try {
                return action.call();
            } catch (Exception e) {
                if (!isRetryable.test(e) || attempt >= policy.maxAttempts()) {
                    throw e instanceof RuntimeException re ? re : new RuntimeException(e);
                }
                long sleepMs = backoffMs / 2 + ThreadLocalRandom.current().nextLong(backoffMs / 2 + 1);
                System.out.printf("  [%s] %s attempt %d failed: %s -> retry in %d ms%n",
                        name, operation, attempt, e.getMessage(), sleepMs);
                synchronized (this) {
                    retryCount++;
                }
                sleep(sleepMs);
                backoffMs *= 2;
            }
        }
    }

    public synchronized int retryCount() {
        return retryCount;
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RuntimeException(e);
        }
    }
}
