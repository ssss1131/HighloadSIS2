package com.ssss.catalog.client;

import com.ssss.catalog.client.bench.Benchmark;
import com.ssss.catalog.client.demo.Demo;

public class ClientApplication {
    public static void main(String[] args) throws Exception {
        String host = env("CATALOG_HOST", "localhost");
        int grpcPort = Integer.parseInt(env("GRPC_PORT", "9090"));
        int restPort = Integer.parseInt(env("REST_PORT", "8080"));

        String mode = args.length > 0 ? args[0] : "";
        switch (mode) {
            case "demo" -> new Demo(host, grpcPort, restPort).run();
            case "bench" -> new Benchmark(host, grpcPort, restPort)
                    .run(args.length > 1 ? Integer.parseInt(args[1]) : 3000);
            default -> System.out.println("Usage: java -jar catalog-client/target/catalog-client.jar demo | bench [iterations]");
        }
    }

    private static String env(String name, String defaultValue) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? defaultValue : value;
    }
}
