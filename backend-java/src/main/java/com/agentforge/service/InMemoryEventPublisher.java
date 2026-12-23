package com.agentforge.service;

import com.agentforge.config.KafkaProperties;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

/**
 * Dependency-light default {@link EventPublisher} that records structured logs
 * and per-topic counters when Kafka is disabled ({@code app.kafka.enabled=false}).
 */
@Service
@ConditionalOnProperty(name = "app.kafka.enabled", havingValue = "false", matchIfMissing = true)
public class InMemoryEventPublisher implements EventPublisher {

    private static final Logger log = LoggerFactory.getLogger(InMemoryEventPublisher.class);

    private final KafkaProperties properties;
    private final ConcurrentHashMap<String, AtomicLong> publishedCounts = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, AtomicLong> failedCounts = new ConcurrentHashMap<>();

    public InMemoryEventPublisher(KafkaProperties properties) {
        this.properties = properties;
        ensureTopic(properties.documentIngestionTopic());
        ensureTopic(properties.finetuningJobsTopic());
        ensureTopic(properties.analyticsEventsTopic());
    }

    @Override
    public void publishDocumentIngestion(String key, Map<String, Object> payload) {
        publish(properties.documentIngestionTopic(), key, payload);
    }

    @Override
    public void publishFinetuningJob(String key, Map<String, Object> payload) {
        publish(properties.finetuningJobsTopic(), key, payload);
    }

    @Override
    public void publishAnalyticsEvent(String key, Map<String, Object> payload) {
        publish(properties.analyticsEventsTopic(), key, payload);
    }

    @Override
    public void publish(String topic, String key, Map<String, Object> payload) {
        String safeTopic = (topic == null || topic.isBlank()) ? properties.analyticsEventsTopic() : topic.trim();
        Map<String, Object> safePayload = payload == null ? Map.of() : payload;
        ensureTopic(safeTopic).incrementAndGet();
        log.info(
                "Published event topic={} key={} broker_mode={} payload_keys={}",
                safeTopic,
                key == null ? "none" : key,
                getBrokerStatus(),
                safePayload.keySet()
        );
    }

    @Override
    public Map<String, Long> getPublishedCounts() {
        Map<String, Long> snapshot = new LinkedHashMap<>();
        publishedCounts.entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .forEach(entry -> snapshot.put(entry.getKey(), entry.getValue().get()));
        return Collections.unmodifiableMap(snapshot);
    }

    @Override
    public Map<String, Long> getFailedCounts() {
        Map<String, Long> snapshot = new LinkedHashMap<>();
        failedCounts.entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .forEach(entry -> snapshot.put(entry.getKey(), entry.getValue().get()));
        return Collections.unmodifiableMap(snapshot);
    }

    @Override
    public boolean isKafkaConnected() {
        return false;
    }

    @Override
    public String getBrokerStatus() {
        return "in-memory-fallback";
    }

    @Override
    public String getBootstrapServers() {
        return properties.bootstrapServers();
    }

    private AtomicLong ensureTopic(String topic) {
        failedCounts.computeIfAbsent(topic, ignored -> new AtomicLong(0));
        return publishedCounts.computeIfAbsent(topic, ignored -> new AtomicLong(0));
    }
}
