package com.agentforge.service;

import com.agentforge.config.KafkaProperties;
import com.agentforge.entity.OutboxEvent;
import com.agentforge.repository.DeadLetterEventRepository;
import com.agentforge.repository.OutboxEventRepository;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Durable Transactional Outbox {@link EventPublisher} backed by PostgreSQL
 * {@code outbox_events} and relayed to Kafka by {@link OutboxRelayService}.
 */
@Service
@Primary
@ConditionalOnProperty(name = "app.kafka.enabled", havingValue = "true")
public class OutboxEventPublisher implements EventPublisher {

    private static final Logger log = LoggerFactory.getLogger(OutboxEventPublisher.class);

    private final KafkaProperties properties;
    private final OutboxEventRepository outboxRepository;
    private final DeadLetterEventRepository deadLetterRepository;
    private final AtomicBoolean lastBrokerReachable = new AtomicBoolean(false);

    public OutboxEventPublisher(
            KafkaProperties properties,
            OutboxEventRepository outboxRepository,
            DeadLetterEventRepository deadLetterRepository
    ) {
        this.properties = properties;
        this.outboxRepository = outboxRepository;
        this.deadLetterRepository = deadLetterRepository;
    }

    @Override
    @Transactional
    public void publishDocumentIngestion(String key, Map<String, Object> payload) {
        publish(properties.documentIngestionTopic(), key, payload);
    }

    @Override
    @Transactional
    public void publishFinetuningJob(String key, Map<String, Object> payload) {
        publish(properties.finetuningJobsTopic(), key, payload);
    }

    @Override
    @Transactional
    public void publishAnalyticsEvent(String key, Map<String, Object> payload) {
        publish(properties.analyticsEventsTopic(), key, payload);
    }

    @Override
    @Transactional
    public void publish(String topic, String key, Map<String, Object> payload) {
        String safeTopic = (topic == null || topic.isBlank()) ? properties.analyticsEventsTopic() : topic.trim();
        OutboxEvent event = outboxRepository.save(new OutboxEvent(safeTopic, key, payload));
        log.debug("Persisted outbox event id={} topic={} key={}", event.getId(), safeTopic, key);
    }

    @Override
    @Transactional(readOnly = true)
    public Map<String, Long> getPublishedCounts() {
        Map<String, Long> counts = new LinkedHashMap<>();
        for (String topic : defaultTopics()) {
            counts.put(topic, outboxRepository.countByTopicAndStatus(topic, "PUBLISHED"));
        }
        return Collections.unmodifiableMap(counts);
    }

    @Override
    @Transactional(readOnly = true)
    public Map<String, Long> getFailedCounts() {
        Map<String, Long> counts = new LinkedHashMap<>();
        for (String topic : defaultTopics()) {
            counts.put(topic, deadLetterRepository.countByTopic(topic));
        }
        return Collections.unmodifiableMap(counts);
    }

    @Override
    public boolean isKafkaConnected() {
        return lastBrokerReachable.get();
    }

    public void setBrokerReachable(boolean reachable) {
        lastBrokerReachable.set(reachable);
    }

    @Override
    public String getBrokerStatus() {
        return lastBrokerReachable.get() ? "kafka-connected" : "outbox-pending-broker-unreachable";
    }

    @Override
    public String getBootstrapServers() {
        return properties.bootstrapServers();
    }

    private List<String> defaultTopics() {
        return List.of(
                properties.documentIngestionTopic(),
                properties.finetuningJobsTopic(),
                properties.analyticsEventsTopic()
        );
    }
}
