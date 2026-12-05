package com.ssss.catalog.server.events;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ssss.catalog.server.repository.ProductCache;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.errors.WakeupException;
import org.apache.kafka.common.serialization.StringDeserializer;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Processes product events in the background, outside of the user's request:
 * invalidates the cached list pages of the category and counts created products per category.
 * All server pods are in one consumer group, so Kafka gives each event to exactly one pod
 * and splits the topic partitions between the pods.
 */
public class EventConsumer implements AutoCloseable {
    private static final String GROUP = "catalog-server";

    private final KafkaConsumer<String, String> consumer;
    private final ProductCache cache;
    private final ObjectMapper mapper = new ObjectMapper();
    private final AtomicLong processed = new AtomicLong();
    private final AtomicLong lagMillis = new AtomicLong();
    private final Thread thread = new Thread(this::run, "kafka-consumer");
    private volatile boolean running = true;

    public EventConsumer(String bootstrapServers, ProductCache cache) {
        Properties props = new Properties();
        props.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers);
        props.put(ConsumerConfig.GROUP_ID_CONFIG, GROUP);
        props.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        props.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "latest");
        props.put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, false); // commit only after processing
        this.consumer = new KafkaConsumer<>(props);
        this.cache = cache;
    }

    public void start() {
        thread.setDaemon(true);
        thread.start();
    }

    private void run() {
        try {
            poll();
        } finally {
            consumer.close();
        }
    }

    private void poll() {
        while (running) {
            try {
                consumer.subscribe(List.of(EventPublisher.TOPIC));
                while (running) {
                    for (ConsumerRecord<String, String> record : consumer.poll(Duration.ofMillis(500))) {
                        handle(record.value());
                    }
                    consumer.commitSync(); // at-least-once: an event may be processed twice, both actions allow that
                }
            } catch (WakeupException e) {
                return;
            } catch (Exception e) {
                System.err.println("Kafka consumer error, retrying in 2 s: " + e.getMessage());
                sleep(2_000);
            }
        }
    }

    private void handle(String json) throws Exception {
        ProductCreatedEvent event = mapper.readValue(json, ProductCreatedEvent.class);
        cache.invalidateCategory(event.category());
        cache.countCreated(event.category());
        processed.incrementAndGet();
        lagMillis.set(System.currentTimeMillis() - event.createdAtMillis());
    }

    public Map<String, Object> stats() {
        return Map.of("processed", processed.get(), "lastLagMs", lagMillis.get());
    }

    @Override
    public void close() {
        running = false;
        consumer.wakeup();
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
