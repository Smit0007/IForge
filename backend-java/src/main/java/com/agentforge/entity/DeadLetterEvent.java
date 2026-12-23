package com.agentforge.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "dead_letter_events")
public class DeadLetterEvent {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "original_event_id")
    private UUID originalEventId;

    @Column(nullable = false, length = 128)
    private String topic;

    @Column(name = "event_key", length = 128)
    private String eventKey;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "jsonb")
    private Map<String, Object> payload = Map.of();

    @Column(name = "last_error", columnDefinition = "text")
    private String lastError;

    @Column(nullable = false)
    private int attempts = 0;

    @Column(name = "failed_at", nullable = false)
    private Instant failedAt = Instant.now();

    public DeadLetterEvent() {
    }

    public DeadLetterEvent(OutboxEvent source, String error) {
        this.originalEventId = source.getId();
        this.topic = source.getTopic();
        this.eventKey = source.getEventKey();
        this.payload = source.getPayload();
        this.lastError = error;
        this.attempts = source.getAttempts();
        this.failedAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public UUID getOriginalEventId() {
        return originalEventId;
    }

    public String getTopic() {
        return topic;
    }

    public String getEventKey() {
        return eventKey;
    }

    public Map<String, Object> getPayload() {
        return payload;
    }

    public String getLastError() {
        return lastError;
    }

    public int getAttempts() {
        return attempts;
    }

    public Instant getFailedAt() {
        return failedAt;
    }
}
