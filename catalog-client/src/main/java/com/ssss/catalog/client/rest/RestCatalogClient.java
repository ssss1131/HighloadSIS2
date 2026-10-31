package com.ssss.catalog.client.rest;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ssss.catalog.client.CatalogClient;
import com.ssss.catalog.client.PayloadMeter;
import com.ssss.catalog.client.RetryPolicy;
import com.ssss.catalog.client.Retryer;
import com.ssss.catalog.client.model.NewProduct;
import com.ssss.catalog.client.model.Product;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.List;

public class RestCatalogClient implements CatalogClient {
    public static class HttpError extends RuntimeException {
        public final int status;

        public HttpError(int status, String body) {
            super("HTTP " + status + " " + body);
            this.status = status;
        }
    }

    private final HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();
    private final ObjectMapper mapper = new ObjectMapper();
    private final String baseUrl;
    private final RetryPolicy policy;
    private final Retryer retryer;
    private final PayloadMeter payloadMeter = new PayloadMeter();
    private volatile String simulatedFault;

    public RestCatalogClient(String host, int port, RetryPolicy policy) {
        this.baseUrl = "http://" + host + ":" + port + "/api/products";
        this.policy = policy;
        this.retryer = new Retryer("rest", policy, RestCatalogClient::isRetryable);
    }

    @Override
    public String protocol() {
        return "REST/JSON";
    }

    @Override
    public Product getProduct(String id) {
        HttpRequest request = newRequest(baseUrl + "/" + id).GET().build();
        return retryer.call("GetProduct", () -> {
            byte[] body = send(request);
            payloadMeter.record("GetProduct", id.length(), body.length);
            return mapper.readValue(body, Product.class);
        });
    }

    @Override
    public List<Product> listProducts(String category, int page, int pageSize) {
        String query = "category=" + URLEncoder.encode(category, StandardCharsets.UTF_8)
                + "&page=" + page + "&size=" + pageSize;
        HttpRequest request = newRequest(baseUrl + "?" + query).GET().build();
        return retryer.call("ListProducts", () -> {
            byte[] body = send(request);
            payloadMeter.record("ListProducts", query.length(), body.length);
            return mapper.readValue(body, new TypeReference<List<Product>>() {
            });
        });
    }

    @Override
    public Product createProduct(String idempotencyKey, NewProduct product) {
        byte[] json = toJson(product);
        HttpRequest.Builder builder = newRequest(baseUrl)
                .header("Idempotency-Key", idempotencyKey)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofByteArray(json));
        if (simulatedFault != null) {
            builder.header("x-simulate-fault", simulatedFault);
        }
        HttpRequest request = builder.build();

        return retryer.call("CreateProduct", () -> {
            byte[] body = send(request);
            payloadMeter.record("CreateProduct", json.length + idempotencyKey.length(), body.length);
            return mapper.readValue(body, Product.class);
        });
    }

    private HttpRequest.Builder newRequest(String url) {
        return HttpRequest.newBuilder(URI.create(url)).timeout(policy.timeout());
    }

    private byte[] send(HttpRequest request) throws IOException, InterruptedException {
        HttpResponse<byte[]> response = http.send(request, HttpResponse.BodyHandlers.ofByteArray());
        if (response.statusCode() >= 300) {
            throw new HttpError(response.statusCode(), new String(response.body(), StandardCharsets.UTF_8));
        }
        return response.body();
    }

    private byte[] toJson(Object value) {
        try {
            return mapper.writeValueAsBytes(value);
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    private static boolean isRetryable(Exception e) {
        if (e instanceof HttpError httpError) {
            return httpError.status == 503 || httpError.status == 504;
        }
        return e instanceof IOException;
    }

    @Override
    public void setSimulatedFault(String fault) {
        this.simulatedFault = fault;
    }

    @Override
    public int retryCount() {
        return retryer.retryCount();
    }

    @Override
    public PayloadMeter payloadMeter() {
        return payloadMeter;
    }

    @Override
    public void close() {
        http.close();
    }
}
