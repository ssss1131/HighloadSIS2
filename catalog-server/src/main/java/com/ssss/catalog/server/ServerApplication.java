package com.ssss.catalog.server;

import com.ssss.catalog.server.grpc.CatalogGrpcService;
import com.ssss.catalog.server.grpc.SimulatedFaultInterceptor;
import com.ssss.catalog.server.model.NewProduct;
import com.ssss.catalog.server.repository.ProductCache;
import com.ssss.catalog.server.repository.ProductRepository;
import com.ssss.catalog.server.rest.RestServer;
import com.ssss.catalog.server.service.CatalogService;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import io.grpc.Grpc;
import io.grpc.InsecureServerCredentials;
import io.grpc.Server;
import io.grpc.ServerInterceptors;
import io.grpc.protobuf.services.ProtoReflectionServiceV1;
import redis.clients.jedis.JedisPool;
import redis.clients.jedis.JedisPoolConfig;

import java.util.List;
import java.util.Random;
import java.util.UUID;

public class ServerApplication {
    public static void main(String[] args) throws Exception {
        int grpcPort = Integer.parseInt(env("GRPC_PORT", "9090"));
        int restPort = Integer.parseInt(env("REST_PORT", "8080"));
        boolean chaosEnabled = Boolean.parseBoolean(env("CHAOS_ENABLED", "false"));

        HikariConfig dbConfig = new HikariConfig();
        dbConfig.setJdbcUrl(env("DB_URL", "jdbc:postgresql://localhost:5433/catalog"));
        dbConfig.setUsername(env("DB_USER", "catalog"));
        dbConfig.setPassword(env("DB_PASSWORD", "catalog"));
        dbConfig.setMaximumPoolSize(20);
        dbConfig.setConnectionTimeout(2_000);
        dbConfig.setConnectionInitSql("SET statement_timeout = 2000");
        HikariDataSource dataSource = new HikariDataSource(dbConfig);

        JedisPool jedisPool = new JedisPool(new JedisPoolConfig(),
                env("REDIS_HOST", "localhost"), Integer.parseInt(env("REDIS_PORT", "6379")),
                500);

        ProductRepository repository = new ProductRepository(dataSource);
        repository.createTablesIfNotExist();
        seedIfNeeded(repository, Integer.parseInt(env("SEED_PRODUCTS", "1000")));

        CatalogService catalogService = new CatalogService(repository, new ProductCache(jedisPool), chaosEnabled);

        Server grpcServer = Grpc.newServerBuilderForPort(grpcPort, InsecureServerCredentials.create())
                .addService(ServerInterceptors.intercept(new CatalogGrpcService(catalogService),
                        new SimulatedFaultInterceptor()))
                .addService(ProtoReflectionServiceV1.newInstance())
                .build()
                .start();

        RestServer restServer = new RestServer(restPort, catalogService);
        restServer.start();

        System.out.printf("Catalog server started: gRPC :%d, REST :%d, chaos=%s%n", grpcPort, restPort, chaosEnabled);

        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            grpcServer.shutdown();
            restServer.stop();
            jedisPool.close();
            dataSource.close();
        }));
        grpcServer.awaitTermination();
    }

    private static void seedIfNeeded(ProductRepository repository, int count) {
        List<String> categories = List.of("electronics", "books", "clothing", "home", "sports", "toys");
        Random random = new Random();
        for (int i = repository.count(); i < count; i++) {
            NewProduct product = new NewProduct(
                    "Product " + i,
                    "High quality item for everyday use. Free delivery and 2 years warranty.",
                    categories.get(random.nextInt(categories.size())),
                    500 + random.nextInt(100_000),
                    random.nextInt(500));
            repository.createIdempotent(UUID.randomUUID().toString(), product.toString(), product);
        }
    }

    private static String env(String name, String defaultValue) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? defaultValue : value;
    }
}
