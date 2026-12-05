package com.ssss.catalog.server.events;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringSerializer;

import java.util.Map;
import java.util.Properties;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Publishes events to Kafka without waiting for Kafka in the request: send() only puts the event
 * into the producer's buffer, a background thread sends it.
 * Kafka is not needed to create a product, so if it is down the circuit breaker opens and
 * events are skipped (the list cache then just lives until its TTL).
 */
public class EventPublisher implements AutoCloseable {
    public static final String TOPIC = "product-events";

    private final KafkaProducer<String, String> producer;
    private final CircuitBreaker breaker;
    private final ObjectMapper mapper = new ObjectMapper();
    private final AtomicLong published = new AtomicLong();
    private final AtomicLong failed = new AtomicLong();

    public EventPublisher(String bootstrapServers, CircuitBreaker breaker) {
        Properties props = new Properties();
        props.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers);
        props.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName());
        props.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName());
        props.put(ProducerConfig.ACKS_CONFIG, "all");
        props.put(ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG, true); // no duplicates on producer retries
        props.put(ProducerConfig.LINGER_MS_CONFIG, 5);              // batch events for 5 ms
        props.put(ProducerConfig.MAX_BLOCK_MS_CONFIG, 200);         // never block a request for long
        props.put(ProducerConfig.DELIVERY_TIMEOUT_MS_CONFIG, 5_000);
        props.put(ProducerConfig.REQUEST_TIMEOUT_MS_CONFIG, 3_000);
        this.producer = new KafkaProducer<>(props);
        this.breaker = breaker;
    }

    public void publish(ProductCreatedEvent event) {
        if (!breaker.tryAcquirePermission()) {
            failed.incrementAndGet(); // circuit is OPEN: Kafka is down, skip the event
            return;
        }
        long start = System.nanoTime();
        try {
            String json = mapper.writeValueAsString(event);
            // key = category: all events of one category go to the same partition, in order
            producer.send(new ProducerRecord<>(TOPIC, event.category(), json), (metadata, error) -> {
                long duration = System.nanoTime() - start;
                if (error == null) {
                    published.incrementAndGet();
                    breaker.onSuccess(duration, TimeUnit.NANOSECONDS);
                } else {
                    failed.incrementAndGet();
                    breaker.onError(duration, TimeUnit.NANOSECONDS, error);
                }
            });
        } catch (Exception e) {
            failed.incrementAndGet();
            breaker.onError(System.nanoTime() - start, TimeUnit.NANOSECONDS, e);
        }
    }

    public Map<String, Object> stats() {
        return Map.of("published", published.get(), "failed", failed.get(),
                "circuitBreaker", breaker.getState().toString());
    }

    @Override
    public void close() {
        producer.close();
    }
}
