package com.ssss.catalog.client.bench;

import com.ssss.catalog.client.CatalogClient;
import com.ssss.catalog.client.PayloadMeter;
import com.ssss.catalog.client.RetryPolicy;
import com.ssss.catalog.client.grpc.GrpcCatalogClient;
import com.ssss.catalog.client.model.NewProduct;
import com.ssss.catalog.client.model.Product;
import com.ssss.catalog.client.rest.RestCatalogClient;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.function.Consumer;

public class Benchmark {
    private static final List<String> CATEGORIES = List.of("electronics", "books", "clothing", "home", "sports", "toys");

    private final String host;
    private final int grpcPort;
    private final int restPort;

    public Benchmark(String host, int grpcPort, int restPort) {
        this.host = host;
        this.grpcPort = grpcPort;
        this.restPort = restPort;
    }

    public void run(int iterations) throws Exception {
        RetryPolicy policy = RetryPolicy.defaults();
        try (CatalogClient rest = new RestCatalogClient(host, restPort, policy);
             CatalogClient grpc = new GrpcCatalogClient(host, grpcPort, policy)) {
            List<String> ids = loadProductIds(grpc);
            System.out.printf("Loaded %d product ids from the server%n", ids.size());
            Random random = new Random();

            List<String> operations = List.of("GetProduct", "ListProducts", "CreateProduct");
            List<Consumer<CatalogClient>> calls = List.of(
                    client -> client.getProduct(ids.get(random.nextInt(ids.size()))),
                    client -> client.listProducts(CATEGORIES.get(random.nextInt(CATEGORIES.size())), 0, 20),
                    client -> client.createProduct(new NewProduct("Bench product " + random.nextInt(1_000_000),
                            "Created by benchmark", "bench", 1000 + random.nextInt(9000), 10)));

            StringBuilder report = new StringBuilder();
            report.append("# gRPC vs REST/JSON\n\n");
            report.append("Calls per operation: ").append(iterations)
                    .append(" (after ").append(iterations / 3).append(" warm-up calls). ")
                    .append("Server, Postgres and Redis in Docker, client on the host machine.\n\n");
            report.append("| Operation | Protocol | avg ms | p50 ms | p95 ms | p99 ms | request bytes | response bytes |\n");
            report.append("|---|---|---:|---:|---:|---:|---:|---:|\n");

            for (int op = 0; op < operations.size(); op++) {
                for (CatalogClient client : List.of(rest, grpc)) {
                    System.out.printf("Measuring %s via %s...%n", operations.get(op), client.protocol());
                    report.append(measure(client, operations.get(op), calls.get(op), iterations));
                }
            }

            System.out.println();
            System.out.println(report);
            Path file = Path.of("results", "benchmark-results.md");
            Files.createDirectories(file.getParent());
            Files.writeString(file, report.toString());
            System.out.println("Saved to " + file.toAbsolutePath());
        }
    }

    private static List<String> loadProductIds(CatalogClient client) {
        List<String> ids = new ArrayList<>();
        for (String category : CATEGORIES) {
            client.listProducts(category, 0, 100).stream().map(Product::id).forEach(ids::add);
        }
        if (ids.isEmpty()) {
            throw new IllegalStateException("Server has no products - is it started with SEED_PRODUCTS > 0?");
        }
        return ids;
    }

    private String measure(CatalogClient client, String operation, Consumer<CatalogClient> call, int iterations) {
        for (int i = 0; i < iterations / 3; i++) {
            call.accept(client);
        }
        client.payloadMeter().reset();

        long[] latencies = new long[iterations];
        for (int i = 0; i < iterations; i++) {
            long start = System.nanoTime();
            call.accept(client);
            latencies[i] = System.nanoTime() - start;
        }
        Arrays.sort(latencies);

        PayloadMeter.Stats payload = client.payloadMeter().get(operation);
        return String.format(Locale.ROOT, "| %s | %s | %.3f | %.3f | %.3f | %.3f | %.0f | %.0f |%n",
                operation, client.protocol(),
                Arrays.stream(latencies).average().orElse(0) / 1e6,
                percentile(latencies, 50), percentile(latencies, 95), percentile(latencies, 99),
                payload.avgRequest(), payload.avgResponse());
    }

    private static double percentile(long[] sorted, int p) {
        int index = (int) Math.ceil(p / 100.0 * sorted.length) - 1;
        return sorted[Math.max(index, 0)] / 1e6;
    }
}
