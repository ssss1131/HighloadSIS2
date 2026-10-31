package com.ssss.catalog.client;

import com.ssss.catalog.client.grpc.GrpcCatalogClient;
import com.ssss.catalog.client.model.NewProduct;
import com.ssss.catalog.client.model.Product;
import com.ssss.catalog.client.rest.RestCatalogClient;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.net.InetSocketAddress;
import java.net.Socket;
import java.time.Duration;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class CatalogIntegrationTest {
    @BeforeAll
    static void checkServerIsRunning() {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress("localhost", 9090), 500);
        } catch (Exception e) {
            Assumptions.abort("Catalog server is not running (docker compose up -d)");
        }
    }

    private static CatalogClient client(String protocol) {
        RetryPolicy policy = new RetryPolicy(3, Duration.ofMillis(1000), Duration.ofMillis(20));
        return protocol.equals("grpc")
                ? new GrpcCatalogClient("localhost", 9090, policy)
                : new RestCatalogClient("localhost", 8080, policy);
    }

    private static String uniqueCategory() {
        return "test-" + UUID.randomUUID().toString().substring(0, 8);
    }

    @ParameterizedTest
    @ValueSource(strings = {"grpc", "rest"})
    void createAndRead(String protocol) {
        try (CatalogClient client = client(protocol)) {
            Product created = client.createProduct(new NewProduct("Test", "d", uniqueCategory(), 100, 1));

            assertEquals(created, client.getProduct(created.id()));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"grpc", "rest"})
    void retryAfterLostResponseDoesNotCreateDuplicate(String protocol) {
        try (CatalogClient client = client(protocol)) {
            String category = uniqueCategory();
            client.setSimulatedFault("fail-after-commit");

            client.createProduct(new NewProduct("Test", "", category, 100, 1));

            assertEquals(1, client.retryCount());
            assertEquals(1, client.listProducts(category, 0, 10).size());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"grpc", "rest"})
    void sameKeyWithDifferentBodyIsRejected(String protocol) {
        try (CatalogClient client = client(protocol)) {
            String key = UUID.randomUUID().toString();
            client.createProduct(key, new NewProduct("A", "", uniqueCategory(), 100, 1));

            assertThrows(RuntimeException.class,
                    () -> client.createProduct(key, new NewProduct("B", "", uniqueCategory(), 100, 1)));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"grpc", "rest"})
    void notFoundIsNotRetried(String protocol) {
        try (CatalogClient client = client(protocol)) {
            assertThrows(RuntimeException.class, () -> client.getProduct("missing"));
            assertEquals(0, client.retryCount());
        }
    }
}
