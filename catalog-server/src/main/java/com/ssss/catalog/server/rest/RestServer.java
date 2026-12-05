package com.ssss.catalog.server.rest;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ssss.catalog.server.exception.ConflictException;
import com.ssss.catalog.server.exception.NotFoundException;
import com.ssss.catalog.server.exception.UnavailableException;
import com.ssss.catalog.server.exception.ValidationException;
import com.ssss.catalog.server.model.NewProduct;
import com.ssss.catalog.server.model.ProductPage;
import com.ssss.catalog.server.service.CatalogService;
import com.ssss.catalog.server.service.SimulatedFault;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

public class RestServer {
    private static final String IDEMPOTENCY_KEY_HEADER = "Idempotency-Key";
    private static final String PATH = "/api/products";
    private static final String NEXT_PAGE_TOKEN_HEADER = "X-Next-Page-Token";

    private final HttpServer server;
    private final ExecutorService executor;
    private final CatalogService catalogService;
    private final ObjectMapper mapper = new ObjectMapper();

    public RestServer(int port, int threads, CatalogService catalogService,
                      BooleanSupplier ready, Supplier<Map<String, Object>> stats) throws IOException {
        this.catalogService = catalogService;
        this.executor = Executors.newFixedThreadPool(threads);
        // without TCP_NODELAY small responses get +40-50 ms (Nagle + delayed ACK)
        System.setProperty("sun.net.httpserver.nodelay", "true");
        this.server = HttpServer.create(new InetSocketAddress(port), 0);
        this.server.setExecutor(executor);
        this.server.createContext(PATH, this::handle);
        // Kubernetes probes: liveness = the process works, readiness = it can serve requests (DB reachable)
        this.server.createContext("/health/live", ex -> respond(ex, 200, Map.of("status", "UP")));
        this.server.createContext("/health/ready", ex -> respond(ex, ready.getAsBoolean() ? 200 : 503,
                Map.of("status", ready.getAsBoolean() ? "UP" : "DOWN")));
        // cache hit/miss, circuit breaker states, Kafka counters - used in the SIS #4 load test
        this.server.createContext("/stats", ex -> respond(ex, 200, stats.get()));
    }

    public void start() {
        server.start();
    }

    public void stop() {
        server.stop(3); // graceful: up to 3 s for requests that are still running
        executor.shutdownNow();
    }

    private void handle(HttpExchange exchange) throws IOException {
        try {
            String method = exchange.getRequestMethod();
            String id = exchange.getRequestURI().getPath().substring(PATH.length()).replace("/", "");

            if (method.equals("GET") && !id.isEmpty()) {
                sendJson(exchange, 200, catalogService.getProduct(id));

            } else if (method.equals("GET")) {
                Map<String, String> params = parseQuery(exchange.getRequestURI().getRawQuery());
                ProductPage page = catalogService.listProducts(
                        params.getOrDefault("category", ""),
                        Integer.parseInt(params.getOrDefault("page", "0")),
                        Integer.parseInt(params.getOrDefault("size", "20")),
                        params.getOrDefault("pageToken", ""));
                // the body stays a JSON array (as in SIS #2), the cursor goes in a header
                exchange.getResponseHeaders().set(NEXT_PAGE_TOKEN_HEADER, page.nextPageToken());
                sendJson(exchange, 200, page.products());

            } else if (method.equals("POST") && id.isEmpty()) {
                NewProduct newProduct = mapper.readValue(exchange.getRequestBody(), NewProduct.class);
                String key = exchange.getRequestHeaders().getFirst(IDEMPOTENCY_KEY_HEADER);
                SimulatedFault fault = SimulatedFault.parse(exchange.getRequestHeaders().getFirst(SimulatedFault.HEADER));
                sendJson(exchange, 201, catalogService.createProduct(key, newProduct, fault));

            } else {
                sendJson(exchange, 404, Map.of("error", "Unknown endpoint"));
            }
        } catch (NotFoundException e) {
            sendJson(exchange, 404, Map.of("error", e.getMessage()));
        } catch (ValidationException | NumberFormatException | IOException e) {
            sendJson(exchange, 400, Map.of("error", String.valueOf(e.getMessage())));
        } catch (ConflictException e) {
            sendJson(exchange, 409, Map.of("error", e.getMessage()));
        } catch (UnavailableException e) {
            sendJson(exchange, 503, Map.of("error", e.getMessage()));
        } catch (Exception e) {
            sendJson(exchange, 500, Map.of("error", "Internal error: " + e.getMessage()));
        } finally {
            exchange.close();
        }
    }

    private void respond(HttpExchange exchange, int status, Object body) throws IOException {
        try {
            sendJson(exchange, status, body);
        } finally {
            exchange.close();
        }
    }

    private void sendJson(HttpExchange exchange, int status, Object body) throws IOException {
        byte[] bytes = mapper.writeValueAsBytes(body);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    private static Map<String, String> parseQuery(String query) {
        Map<String, String> params = new HashMap<>();
        if (query == null) {
            return params;
        }
        for (String pair : query.split("&")) {
            String[] parts = pair.split("=", 2);
            params.put(parts[0], parts.length > 1 ? URLDecoder.decode(parts[1], StandardCharsets.UTF_8) : "");
        }
        return params;
    }
}
