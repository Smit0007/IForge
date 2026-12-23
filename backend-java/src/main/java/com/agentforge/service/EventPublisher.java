package com.agentforge.service;

import java.util.Map;

/**
 * Abstraction for publishing asynchronous platform events to Kafka topics
 * (document ingestion, fine-tuning jobs, and analytics events).
 */
public interface EventPublisher {

    void publishDocumentIngestion(String key, Map<String, Object> payload);

    void publishFinetuningJob(String key, Map<String, Object> payload);

    void publishAnalyticsEvent(String key, Map<String, Object> payload);

    void publish(String topic, String key, Map<String, Object> payload);

    Map<String, Long> getPublishedCounts();

    Map<String, Long> getFailedCounts();

    boolean isKafkaConnected();

    String getBrokerStatus();

    String getBootstrapServers();
}
