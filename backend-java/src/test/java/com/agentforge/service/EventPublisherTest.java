package com.agentforge.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.agentforge.config.KafkaProperties;
import java.util.Map;
import org.junit.jupiter.api.Test;

class EventPublisherTest {

    @Test
    void tracksCountsForDefaultTopicsInFallbackMode() {
        KafkaProperties props = new KafkaProperties(
                false,
                "localhost:9092",
                "document.ingestion",
                "finetuning.jobs",
                "analytics.events"
        );
        EventPublisher publisher = new InMemoryEventPublisher(props);

        assertFalse(publisher.isKafkaConnected());
        assertEquals("in-memory-fallback", publisher.getBrokerStatus());

        publisher.publishDocumentIngestion("file-1", Map.of("projectId", "p1"));
        publisher.publishDocumentIngestion("file-2", Map.of("projectId", "p1"));
        publisher.publishFinetuningJob("job-1", Map.of("model", "critic-v1"));
        publisher.publishAnalyticsEvent("evt-1", Map.of("cacheHit", true));

        Map<String, Long> counts = publisher.getPublishedCounts();
        assertEquals(2L, counts.get("document.ingestion"));
        assertEquals(1L, counts.get("finetuning.jobs"));
        assertEquals(1L, counts.get("analytics.events"));
        assertEquals(0L, publisher.getFailedCounts().get("document.ingestion"));
    }

    @Test
    void alwaysReportsFallbackEvenWhenKafkaFlagEnabled() {
        KafkaProperties props = new KafkaProperties(
                true,
                "kafka:9092",
                "document.ingestion",
                "finetuning.jobs",
                "analytics.events"
        );
        EventPublisher publisher = new InMemoryEventPublisher(props);

        assertFalse(publisher.isKafkaConnected());
        assertEquals("in-memory-fallback", publisher.getBrokerStatus());
        assertEquals("kafka:9092", publisher.getBootstrapServers());

        publisher.publish("custom.topic", "k1", Map.of("ok", true));
        assertEquals(1L, publisher.getPublishedCounts().get("custom.topic"));
    }
}
