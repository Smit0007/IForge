package com.agentforge.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app.kafka")
public record KafkaProperties(
        boolean enabled,
        String bootstrapServers,
        String documentIngestionTopic,
        String finetuningJobsTopic,
        String analyticsEventsTopic
) {
    public KafkaProperties {
        if (bootstrapServers == null || bootstrapServers.isBlank()) {
            bootstrapServers = "localhost:9092";
        }
        if (documentIngestionTopic == null || documentIngestionTopic.isBlank()) {
            documentIngestionTopic = "document.ingestion";
        }
        if (finetuningJobsTopic == null || finetuningJobsTopic.isBlank()) {
            finetuningJobsTopic = "finetuning.jobs";
        }
        if (analyticsEventsTopic == null || analyticsEventsTopic.isBlank()) {
            analyticsEventsTopic = "analytics.events";
        }
    }
}
