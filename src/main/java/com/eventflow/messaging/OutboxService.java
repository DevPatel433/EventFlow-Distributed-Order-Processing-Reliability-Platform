package com.eventflow.messaging;

import com.eventflow.domain.OutboxEvent;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.time.Clock;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Transactional Outbox, write side. Events are inserted in the SAME database transaction as the
 * state change they describe, so "order saved but event lost" cannot happen. {@link OutboxRelay}
 * ships them to SQS afterwards.
 */
@Service
public class OutboxService {

    @PersistenceContext
    private EntityManager em;

    private final ObjectMapper mapper;
    private final Clock clock;

    public OutboxService(ObjectMapper mapper, Clock clock) {
        this.mapper = mapper;
        this.clock = clock;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void enqueue(Destination destination, EventType type, UUID orderId, String correlationId) {
        UUID id = UUID.randomUUID();
        var now = clock.instant();
        var envelope = new EventEnvelope(id, type, orderId, correlationId, now);
        try {
            em.persist(new OutboxEvent(id, orderId, type, destination, mapper.writeValueAsString(envelope), correlationId, now));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Cannot serialise event " + type, e);
        }
    }
}
