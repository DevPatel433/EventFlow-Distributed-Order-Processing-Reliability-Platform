package com.eventflow.domain;

import com.eventflow.messaging.Destination;
import com.eventflow.messaging.EventType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "outbox_events")
public class OutboxEvent {

    @Id
    private UUID id;

    @Column(name = "aggregate_id", nullable = false)
    private UUID aggregateId;

    @Enumerated(EnumType.STRING)
    @Column(name = "event_type", nullable = false)
    private EventType eventType;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Destination destination;

    @Column(nullable = false)
    private String payload;

    @Column(name = "correlation_id")
    private String correlationId;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "published_at")
    private Instant publishedAt;

    @Column(nullable = false)
    private int attempts;

    protected OutboxEvent() {}

    public OutboxEvent(UUID id, UUID aggregateId, EventType type, Destination destination,
                       String payload, String correlationId, Instant now) {
        this.id = id;
        this.aggregateId = aggregateId;
        this.eventType = type;
        this.destination = destination;
        this.payload = payload;
        this.correlationId = correlationId;
        this.createdAt = now;
    }

    public void markPublished(Instant now) { this.publishedAt = now; this.attempts++; }
    public void recordFailure() { this.attempts++; }

    public UUID getId() { return id; }
    public Destination getDestination() { return destination; }
    public String getPayload() { return payload; }
    public String getCorrelationId() { return correlationId; }
    public int getAttempts() { return attempts; }
}
