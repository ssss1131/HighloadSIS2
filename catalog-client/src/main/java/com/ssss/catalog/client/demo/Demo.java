package com.ssss.catalog.client.demo;

import com.ssss.catalog.client.CatalogClient;
import com.ssss.catalog.client.RetryPolicy;
import com.ssss.catalog.client.grpc.GrpcCatalogClient;
import com.ssss.catalog.client.model.NewProduct;
import com.ssss.catalog.client.model.Product;
import com.ssss.catalog.client.rest.RestCatalogClient;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

public class Demo {
    private final String host;
    private final int grpcPort;
    private final int restPort;

    public Demo(String host, int grpcPort, int restPort) {
        this.host = host;
        this.grpcPort = grpcPort;
        this.restPort = restPort;
    }

    public void run() throws InterruptedException {
        RetryPolicy policy = new RetryPolicy(3, Duration.ofMillis(500), Duration.ofMillis(100));

        for (CatalogClient client : List.of(
                new GrpcCatalogClient(host, grpcPort, policy),
                new RestCatalogClient(host, restPort, policy))) {
            try (client) {
                System.out.println("\n================ " + client.protocol() + " ================");
                lostResponse(client);
                slowServer(client);
                notFound(client);
            }
        }
    }

    private void lostResponse(CatalogClient client) {
        System.out.println("\n1) Response lost after commit");
        String category = uniqueCategory();

        client.setSimulatedFault("fail-after-commit");
        Product product = client.createProduct(new NewProduct("Demo product", "", category, 1000, 1));
        client.setSimulatedFault(null);

        System.out.printf("   created %s, products in category: %d (expected 1)%n",
                product.id(), countInCategory(client, category));
    }

    private void slowServer(CatalogClient client) throws InterruptedException {
        System.out.println("\n2) Server is slower (700 ms) than client timeout (500 ms)");
        String category = uniqueCategory();
        String key = UUID.randomUUID().toString();
        NewProduct product = new NewProduct("Slow product", "", category, 1000, 1);

        client.setSimulatedFault("delay=700");
        try {
            client.createProduct(key, product);
        } catch (RuntimeException e) {
            System.out.println("   client gave up: " + e.getMessage());
        }
        client.setSimulatedFault(null);
        Thread.sleep(1000);

        System.out.printf("   products in category: %d (3 attempts reached the server, but only 1 product)%n",
                countInCategory(client, category));
        Product existing = client.createProduct(key, product);
        System.out.printf("   later retry with the same key returns the existing product %s, products: %d%n",
                existing.id(), countInCategory(client, category));
    }

    private void notFound(CatalogClient client) {
        System.out.println("\n3) Not found error is not retried");
        int retriesBefore = client.retryCount();
        try {
            client.getProduct("no-such-id");
        } catch (RuntimeException e) {
            System.out.printf("   %s, retries: %d%n", e.getMessage(), client.retryCount() - retriesBefore);
        }
    }

    private static String uniqueCategory() {
        return "demo-" + UUID.randomUUID().toString().substring(0, 8);
    }

    private static int countInCategory(CatalogClient client, String category) {
        return client.listProducts(category, 0, 100).size();
    }
}
