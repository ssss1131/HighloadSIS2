package com.ssss.catalog.client;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public class PayloadMeter {
    public static class Stats {
        long calls;
        long requestBytes;
        long responseBytes;

        public double avgRequest() {
            return calls == 0 ? 0 : (double) requestBytes / calls;
        }

        public double avgResponse() {
            return calls == 0 ? 0 : (double) responseBytes / calls;
        }
    }

    private final Map<String, Stats> stats = new ConcurrentHashMap<>();

    public synchronized void record(String operation, long requestBytes, long responseBytes) {
        Stats s = stats.computeIfAbsent(operation, k -> new Stats());
        s.calls++;
        s.requestBytes += requestBytes;
        s.responseBytes += responseBytes;
    }

    public Stats get(String operation) {
        return stats.getOrDefault(operation, new Stats());
    }

    public void reset() {
        stats.clear();
    }
}
