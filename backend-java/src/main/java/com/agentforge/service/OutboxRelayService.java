package com.agentforge.service;

import com.agentforge.entity.DeadLetterEvent;
import com.agentforge.entity.OutboxEvent;
import com.agentforge.repository.DeadLetterEventRepository;
import com.agentforge.repository.OutboxEventRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.header.internals.RecordHeader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.core.KafkaOperations;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Periodically relays pending {@code outbox_events} to Kafka with idempotency
 * headers ({@code X-Event-Id}), bounded retries, and dead-letter persistence.
 */
@Service
@ConditionalOnProperty(name = "app.kafka.enabled", havingValue = "true")
public class OutboxRelayService {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelayService.class);
    static final int MAX_ATTEMPTS = 5;

    private final OutboxEventRepository outboxRepository;
    private final DeadLetterEventRepository deadLetterRepository;
    private final OutboxEventPublisher outboxEventPublisher;
    private final KafkaOperations<String, String> kafkaTemplate;
    private final ObjectMapper objectMapper;

    public OutboxRelayService(
            OutboxEventRepository outboxRepository,
            DeadLetterEventRepository deadLetterRepository,
            OutboxEventPublisher outboxEventPublisher,
            KafkaOperations<String, String> kafkaTemplate,
            ObjectMapper objectMapper
    ) {
        this.outboxRepository = outboxRepository;
        this.deadLetterRepository = deadLetterRepository;
        this.outboxEventPublisher = outboxEventPublisher;
        this.kafkaTemplate = kafkaTemplate;
        this.objectMapper = objectMapper;
    }

    @Scheduled(fixedDelayString = "${app.kafka.outbox-poll-ms:3000}")
    @Transactional
    public void relayPendingEvents() {
        List<OutboxEvent> pending = outboxRepository.claimPendingBatch(50);
        if (pending.isEmpty()) {
            return;
        }
        for (OutboxEvent event : pending) {
            relaySingle(event);
        }
    }

    void relaySingle(OutboxEvent event) {
        try {
            String value = objectMapper.writeValueAsString(event.getPayload());
            ProducerRecord<String, String> record = new ProducerRecord<>(
                    event.getTopic(),
                    event.getEventKey(),
                    value
            );
            record.headers().add(new RecordHeader(
                    "X-Event-Id",
                    String.valueOf(event.getId()).getBytes(StandardCharsets.UTF_8)
            ));
            kafkaTemplate.send(record).get(10, TimeUnit.SECONDS);

            event.setStatus("PUBLISHED");
            event.setPublishedAt(Instant.now());
            event.setLastError(null);
            outboxRepository.save(event);
            outboxEventPublisher.setBrokerReachable(true);
            log.info("Relayed outbox event id={} topic={} key={}", event.getId(), event.getTopic(), event.getEventKey());
        } catch (Exception ex) {
            outboxEventPublisher.setBrokerReachable(false);
            int attempts = event.getAttempts() + 1;
            event.setAttempts(attempts);
            String errorMsg = ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage();
            event.setLastError(errorMsg.length() > 1000 ? errorMsg.substring(0, 1000) : errorMsg);

            if (attempts >= MAX_ATTEMPTS) {
                event.setStatus("DEAD");
                deadLetterRepository.save(new DeadLetterEvent(event, event.getLastError()));
                log.error("Outbox event id={} moved to dead_letter_events after {} attempts: {}",
                        event.getId(), attempts, errorMsg);
            } else {
                log.warn("Outbox relay failed for id={} (attempt {}/{}): {}",
                        event.getId(), attempts, MAX_ATTEMPTS, errorMsg);
            }
            outboxRepository.save(event);
        }
    }
}
