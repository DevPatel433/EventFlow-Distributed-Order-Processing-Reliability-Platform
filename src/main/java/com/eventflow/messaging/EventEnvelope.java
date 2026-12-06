package com.eventflow.messaging;

import java.time.Instant;
import java.util.UUID;

/**
 * Message body. Deliberately carries only identifiers: handlers load the current order state from
 * PostgreSQL, so a delayed or replayed message can never overwrite newer data with stale data.
 */
public record EventEnvelope(UUID eventId, EventType type, UUID orderId, String correlationId, Instant occurredAt) {}
