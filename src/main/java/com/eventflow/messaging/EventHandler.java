package com.eventflow.messaging;

public interface EventHandler {
    /** Stable consumer name; part of the (consumer, event_id) idempotency key. */
    String name();

    Destination destination();

    /** Must be idempotent. Throwing means "retry later" (SQS redelivers with backoff, then DLQ). */
    void handle(EventEnvelope event) throws Exception;
}
