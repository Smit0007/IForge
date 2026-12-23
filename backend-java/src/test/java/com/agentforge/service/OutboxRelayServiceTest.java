package com.agentforge.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.agentforge.config.KafkaProperties;
import com.agentforge.entity.DeadLetterEvent;
import com.agentforge.entity.OutboxEvent;
import com.agentforge.repository.DeadLetterEventRepository;
import com.agentforge.repository.OutboxEventRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.core.KafkaOperations;
import org.springframework.kafka.support.SendResult;

class OutboxRelayServiceTest {

    private static OutboxEventPublisher realPublisher(
            OutboxEventRepository outboxRepo,
            DeadLetterEventRepository dlqRepo
    ) {
        return new OutboxEventPublisher(
                new KafkaProperties(true, "localhost:9092", "document.ingestion", "finetuning.jobs", "analytics.events"),
                outboxRepo,
                dlqRepo
        );
    }

    @Test
    @SuppressWarnings("unchecked")
    void marksPublishedAndSetsBrokerReachableOnAck() {
        OutboxEventRepository outboxRepo = mock(OutboxEventRepository.class);
        DeadLetterEventRepository dlqRepo = mock(DeadLetterEventRepository.class);
        OutboxEventPublisher publisher = realPublisher(outboxRepo, dlqRepo);
        KafkaOperations<String, String> kafkaTemplate = mock(KafkaOperations.class);

        when(kafkaTemplate.send(any(ProducerRecord.class)))
                .thenReturn(CompletableFuture.completedFuture(null));

        OutboxRelayService relay = new OutboxRelayService(
                outboxRepo, dlqRepo, publisher, kafkaTemplate, new ObjectMapper()
        );
        OutboxEvent event = new OutboxEvent("document.ingestion", "file-1", Map.of("ok", true));

        relay.relaySingle(event);

        assertEquals("PUBLISHED", event.getStatus());
        assertNotNull(event.getPublishedAt());
        assertTrue(publisher.isKafkaConnected());
        assertEquals("kafka-connected", publisher.getBrokerStatus());
        verify(outboxRepo).save(event);
    }

    @Test
    @SuppressWarnings("unchecked")
    void retriesThenMovesToDeadLetterAfterMaxAttempts() {
        OutboxEventRepository outboxRepo = mock(OutboxEventRepository.class);
        DeadLetterEventRepository dlqRepo = mock(DeadLetterEventRepository.class);
        OutboxEventPublisher publisher = realPublisher(outboxRepo, dlqRepo);
        publisher.setBrokerReachable(true);
        KafkaOperations<String, String> kafkaTemplate = mock(KafkaOperations.class);

        CompletableFuture<SendResult<String, String>> failed = new CompletableFuture<>();
        failed.completeExceptionally(new RuntimeException("broker down"));
        when(kafkaTemplate.send(any(ProducerRecord.class))).thenReturn(failed);

        OutboxRelayService relay = new OutboxRelayService(
                outboxRepo, dlqRepo, publisher, kafkaTemplate, new ObjectMapper()
        );
        OutboxEvent event = new OutboxEvent("analytics.events", "evt-1", Map.of("k", "v"));
        event.setAttempts(OutboxRelayService.MAX_ATTEMPTS - 1);

        relay.relaySingle(event);

        assertEquals("DEAD", event.getStatus());
        assertEquals(OutboxRelayService.MAX_ATTEMPTS, event.getAttempts());
        assertFalse(publisher.isKafkaConnected());
        assertEquals("outbox-pending-broker-unreachable", publisher.getBrokerStatus());
        verify(dlqRepo).save(any(DeadLetterEvent.class));
        verify(outboxRepo).save(event);
    }
}
