package com.eventflow.messaging;

import com.eventflow.config.EventFlowProperties;
import com.eventflow.domain.Order;
import com.eventflow.domain.OrderRepository;
import com.eventflow.domain.OrderStatus;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Recovery worker. Safety net for orders that stopped progressing (lost message, purged queue,
 * long outage). It re-enqueues the event for the order's current stage. This is safe because
 * handlers are state-guarded (they only act if the order is in the expected status) and
 * idempotent. Touching updatedAt prevents re-enqueueing every scan.
 */
@Component
public class StuckOrderRecovery {

    private static final Logger log = LoggerFactory.getLogger(StuckOrderRecovery.class);

    private final OrderRepository orders;
    private final OutboxService outbox;
    private final TransactionTemplate tx;
    private final EventFlowProperties props;
    private final Clock clock;
    private final MeterRegistry metrics;

    public StuckOrderRecovery(OrderRepository orders, OutboxService outbox, TransactionTemplate tx,
                              EventFlowProperties props, Clock clock, MeterRegistry metrics) {
        this.orders = orders;
        this.outbox = outbox;
        this.tx = tx;
        this.props = props;
        this.clock = clock;
        this.metrics = metrics;
    }

    @Scheduled(fixedDelayString = "${eventflow.recovery.scan-interval-ms:60000}",
               initialDelayString = "${eventflow.recovery.scan-interval-ms:60000}")
    public void scan() {
        try {
            int n = recoverStuckOrders();
            if (n > 0) {
                log.warn("Recovery re-enqueued events for {} stuck order(s)", n);
            }
        } catch (RuntimeException e) {
            log.error("Stuck-order scan failed", e);
        }
    }

    public int recoverStuckOrders() {
        Integer count = tx.execute(status -> {
            var cutoff = clock.instant().minus(props.recovery().stuckAfter());
            int n = 0;
            for (Order o : orders.findTop100ByStatusAndUpdatedAtBefore(OrderStatus.PENDING, cutoff)) {
                outbox.enqueue(Destination.INVENTORY, EventType.ORDER_CREATED, o.getId(), o.getCorrelationId());
                o.touch(clock.instant());
                n++;
            }
            for (Order o : orders.findTop100ByStatusAndUpdatedAtBefore(OrderStatus.INVENTORY_RESERVED, cutoff)) {
                outbox.enqueue(Destination.PAYMENT, EventType.INVENTORY_RESERVED, o.getId(), o.getCorrelationId());
                o.touch(clock.instant());
                n++;
            }
            return n;
        });
        if (count != null && count > 0) {
            metrics.counter("eventflow.recovery.reenqueued").increment(count);
        }
        return count == null ? 0 : count;
    }
}
