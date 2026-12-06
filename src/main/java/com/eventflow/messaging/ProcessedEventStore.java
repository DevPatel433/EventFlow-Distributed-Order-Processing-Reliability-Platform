package com.eventflow.messaging;

import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Consumer idempotency. Call inside the same transaction as the business change: if that
 * transaction rolls back, the marker rolls back too, so the retry is processed normally.
 * If two copies of the same event race, the primary key makes exactly one insert win.
 */
@Component
public class ProcessedEventStore {

    private final JdbcTemplate jdbc;

    public ProcessedEventStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** @return true if this (consumer, event) had not been processed before. */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean markIfFirst(String consumer, UUID eventId) {
        return jdbc.update("""
                insert into processed_events (consumer, event_id, processed_at)
                values (?, ?, now()) on conflict do nothing
                """, consumer, eventId) == 1;
    }
}
