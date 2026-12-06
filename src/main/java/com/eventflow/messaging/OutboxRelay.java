package com.eventflow.messaging;

import com.eventflow.config.EventFlowProperties;
import com.eventflow.domain.OutboxEvent;
import com.eventflow.domain.OutboxEventRepository;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Transactional Outbox, publish side (polling publisher). Delivery is AT-LEAST-ONCE: if the process
 * dies after SQS accepts a message but before the row is marked published, the event is sent again.
 * That is safe because every consumer is idempotent (see {@link ProcessedEventStore}).
 */
@Component
public class OutboxRelay {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);

    private final OutboxEventRepository repo;
    private final SqsPublisher publisher;
    private final TransactionTemplate tx;
    private final EventFlowProperties props;
    private final Clock clock;
    private final MeterRegistry metrics;

    public OutboxRelay(OutboxEventRepository repo, SqsPublisher publisher, TransactionTemplate tx,
                       EventFlowProperties props, Clock clock, MeterRegistry metrics) {
        this.repo = repo;
        this.publisher = publisher;
        this.tx = tx;
        this.props = props;
        this.clock = clock;
        this.metrics = metrics;
    }

    @Scheduled(fixedDelayString = "${eventflow.outbox.poll-interval-ms:500}")
    public void poll() {
        try {
            publishBatch();
        } catch (RuntimeException e) {
            log.error("Outbox poll failed; will retry on next tick", e);
        }
    }

    public int publishBatch() {
        Integer sent = tx.execute(status -> {
            int count = 0;
            for (OutboxEvent event : repo.lockUnpublished(props.outbox().batchSize())) {
                MDC.put("correlationId", String.valueOf(event.getCorrelationId()));
                try {
                    publisher.send(event.getDestination(), event.getPayload());
                    event.markPublished(clock.instant());
                    count++;
                } catch (RuntimeException e) {
                    // Stop the batch to preserve ordering; the row stays unpublished and is retried next tick.
                    event.recordFailure();
                    metrics.counter("eventflow.outbox.publish.failures").increment();
                    log.warn("Failed to publish outbox event {} (attempt {})", event.getId(), event.getAttempts(), e);
                    break;
                } finally {
                    MDC.remove("correlationId");
                }
            }
            return count;
        });
        return sent == null ? 0 : sent;
    }
}
