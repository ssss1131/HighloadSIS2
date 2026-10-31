package com.ssss.catalog.server.service;

public record SimulatedFault(long delayMs, boolean failAfterCommit) {
    public static final String HEADER = "x-simulate-fault";
    public static final SimulatedFault NONE = new SimulatedFault(0, false);

    public static SimulatedFault parse(String headerValue) {
        if (headerValue == null || headerValue.isBlank()) {
            return NONE;
        }
        if (headerValue.equals("fail-after-commit")) {
            return new SimulatedFault(0, true);
        }
        if (headerValue.startsWith("delay=")) {
            return new SimulatedFault(Long.parseLong(headerValue.substring("delay=".length())), false);
        }
        return NONE;
    }
}
