package com.ssss.catalog.server;

import com.ssss.catalog.server.events.EventConsumer;
import com.ssss.catalog.server.events.EventPublisher;
import com.ssss.catalog.server.grpc.CatalogGrpcService;
import com.ssss.catalog.server.grpc.SimulatedFaultInterceptor;
import com.ssss.catalog.server.repository.PartitionMaintenance;
import com.ssss.catalog.server.repository.ProductCache;
import com.ssss.catalog.server.repository.ProductRepository;
import com.ssss.catalog.server.resilience.Resilience;
import com.ssss.catalog.server.rest.RestServer;
import com.ssss.catalog.server.service.CatalogService;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import io.github.resilience4j.bulkhead.Bulkhead;
import io.grpc.Grpc;
import io.grpc.InsecureServerCredentials;
import io.grpc.Server;
import io.grpc.ServerInterceptors;
import io.grpc.protobuf.services.ProtoReflectionServiceV1;
import redis.clients.jedis.JedisPool;
import redis.clients.jedis.JedisPoolConfig;

import java.util.LinkedHashMap;
import java.util.Map;

public class ServerApplication {
    public static void main(String[] args) throws Exception {
        int grpcPort = Integer.parseInt(env("GRPC_PORT", "9090"));
        int restPort = Integer.parseInt(env("REST_PORT", "8080"));
        boolean chaosEnabled = Boolean.parseBoolean(env("CHAOS_ENABLED", "false"));
        boolean cacheEnabled = Boolean.parseBoolean(env("CACHE_ENABLED", "true"));

        String primaryUrl = env("DB_URL", "jdbc:postgresql://localhost:5433/catalog");
        String readUrl = env("DB_READ_URL", primaryUrl);
        HikariDataSource dataSource = pool("primary", primaryUrl);
        // reads (GetProduct, ListProducts) go to the read replica, writes to the primary
        HikariDataSource readDataSource = readUrl.equals(primaryUrl) ? dataSource : pool("replica", readUrl);

        JedisPool jedisPool = new JedisPool(new JedisPoolConfig(),
                env("REDIS_HOST", "localhost"), Integer.parseInt(env("REDIS_PORT", "6379")),
                500);

        // tables and test data are created by db/init/*.sql when the postgres container starts
        ProductRepository repository = new ProductRepository(dataSource, readDataSource);
        PartitionMaintenance partitions = new PartitionMaintenance(dataSource,
                Integer.parseInt(env("KEY_RETENTION_DAYS", "7")));
        partitions.start();
        ProductCache cache = new ProductCache(jedisPool, cacheEnabled, Resilience.circuitBreaker("redis"));

        // Kafka is optional: without KAFKA_BOOTSTRAP the service works as in SIS #3
        String kafka = env("KAFKA_BOOTSTRAP", "");
        EventPublisher events = kafka.isEmpty() ? null : new EventPublisher(kafka, Resilience.circuitBreaker("kafka"));
        EventConsumer consumer = kafka.isEmpty() ? null : new EventConsumer(kafka, cache);
        if (consumer != null) {
            consumer.start();
        }

        // bulkhead size = DB pool size: more parallel DB calls than connections would only wait in the pool queue
        int poolSize = Integer.parseInt(env("DB_POOL_SIZE", "20"));
        Bulkhead dbBulkhead = Resilience.bulkhead("db", poolSize);
        CatalogService catalogService = new CatalogService(repository, cache, events, dbBulkhead, chaosEnabled);

        Server grpcServer = Grpc.newServerBuilderForPort(grpcPort, InsecureServerCredentials.create())
                .addService(ServerInterceptors.intercept(new CatalogGrpcService(catalogService),
                        new SimulatedFaultInterceptor()))
                .addService(ProtoReflectionServiceV1.newInstance())
                .build()
                .start();

        String pod = env("HOSTNAME", "local");
        RestServer restServer = new RestServer(restPort, Integer.parseInt(env("HTTP_THREADS", "32")), catalogService,
                repository::ping,
                () -> {
                    Map<String, Object> stats = new LinkedHashMap<>();
                    stats.put("pod", pod);
                    stats.put("cache", cache.stats());
                    stats.put("db", catalogService.stats());
                    stats.put("kafkaProducer", events == null ? "disabled" : events.stats());
                    stats.put("kafkaConsumer", consumer == null ? "disabled" : consumer.stats());
                    return stats;
                });
        restServer.start();

        System.out.printf("Catalog server started: gRPC :%d, REST :%d, chaos=%s, cache=%s, kafka=%s, reads from %s%n",
                grpcPort, restPort, chaosEnabled, cacheEnabled, kafka.isEmpty() ? "off" : kafka, readUrl);

        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            partitions.stop();
            if (consumer != null) {
                consumer.close();
            }
            if (events != null) {
                events.close();
            }
            grpcServer.shutdown();
            restServer.stop();
            jedisPool.close();
            readDataSource.close();
            dataSource.close();
        }));
        grpcServer.awaitTermination();
    }

    private static HikariDataSource pool(String name, String url) {
        HikariConfig config = new HikariConfig();
        config.setPoolName(name);
        config.setJdbcUrl(url);
        config.setUsername(env("DB_USER", "catalog"));
        config.setPassword(env("DB_PASSWORD", "catalog"));
        config.setMaximumPoolSize(Integer.parseInt(env("DB_POOL_SIZE", "20")));
        config.setConnectionTimeout(2_000);
        // statement_timeout (2 s) is set on the DB role, see db/init/03-indexes.sql
        return new HikariDataSource(config);
    }

    private static String env(String name, String defaultValue) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? defaultValue : value;
    }
}
