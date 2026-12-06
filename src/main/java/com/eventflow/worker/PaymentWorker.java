package com.eventflow.worker;

import com.eventflow.domain.Order;
import com.eventflow.domain.OrderRepository;
import com.eventflow.domain.OrderStatus;
import com.eventflow.domain.Payment;
import com.eventflow.domain.PaymentRepository;
import com.eventflow.domain.PaymentStatus;
import com.eventflow.messaging.Destination;
import com.eventflow.messaging.EventEnvelope;
import com.eventflow.messaging.EventHandler;
import com.eventflow.messaging.EventMetrics;
import com.eventflow.messaging.EventType;
import com.eventflow.messaging.OutboxService;
import com.eventflow.messaging.ProcessedEventStore;
import com.eventflow.service.OrderStatusCache;
import java.time.Clock;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Handles INVENTORY_RESERVED: charge, then confirm the order or fail it (which triggers stock release).
 * Failed payments never result in a confirmed order. A gateway outage throws, the transaction rolls
 * back (including the idempotency marker) and SQS retries with exponential backoff.
 */
@Component
public class PaymentWorker implements EventHandler {

    static final String NAME = "payment";

    private final OrderRepository orders;
    private final PaymentRepository payments;
    private final PaymentGateway gateway;
    private final OutboxService outbox;
    private final ProcessedEventStore processed;
    private final OrderStatusCache cache;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final EventMetrics metrics;

    public PaymentWorker(OrderRepository orders, PaymentRepository payments, PaymentGateway gateway,
                         OutboxService outbox, ProcessedEventStore processed, OrderStatusCache cache,
                         TransactionTemplate tx, Clock clock, EventMetrics metrics) {
        this.orders = orders;
        this.payments = payments;
        this.gateway = gateway;
        this.outbox = outbox;
        this.processed = processed;
        this.cache = cache;
        this.tx = tx;
        this.clock = clock;
        this.metrics = metrics;
    }

    @Override public String name() { return NAME; }
    @Override public Destination destination() { return Destination.PAYMENT; }

    @Override
    public void handle(EventEnvelope event) {
        tx.executeWithoutResult(status -> {
            if (!processed.markIfFirst(NAME, event.eventId())) {
                metrics.record(NAME, "duplicate");
                return;
            }
            if (event.type() != EventType.INVENTORY_RESERVED) {
                return;
            }
            Order order = orders.findWithItemsById(event.orderId())
                    .orElseThrow(() -> new IllegalStateException("Order not found: " + event.orderId()));
            if (order.getStatus() != OrderStatus.INVENTORY_RESERVED) { // state guard
                metrics.record(NAME, "skipped");
                return;
            }
            var now = clock.instant();
            // At most one payment per order (unique constraint); reuse the recorded outcome on any replay.
            Payment payment = payments.findByOrderId(order.getId()).orElseGet(() -> {
                var result = gateway.charge(order.getId(), order.getTotalAmount());
                return payments.save(new Payment(order.getId(), order.getTotalAmount(),
                        result.approved() ? PaymentStatus.APPROVED : PaymentStatus.DECLINED, result.reason(), now));
            });

            if (payment.getStatus() == PaymentStatus.APPROVED) {
                order.transitionTo(OrderStatus.CONFIRMED, null, now);
                outbox.enqueue(Destination.INVENTORY, EventType.PAYMENT_SUCCEEDED, order.getId(), event.correlationId());
                outbox.enqueue(Destination.NOTIFICATION, EventType.PAYMENT_SUCCEEDED, order.getId(), event.correlationId());
            } else {
                order.transitionTo(OrderStatus.PAYMENT_FAILED, payment.getReason(), now);
                outbox.enqueue(Destination.INVENTORY, EventType.PAYMENT_FAILED, order.getId(), event.correlationId());
                outbox.enqueue(Destination.NOTIFICATION, EventType.PAYMENT_FAILED, order.getId(), event.correlationId());
            }
            cache.evictAfterCommit(order.getId());
            metrics.record(NAME, "processed");
        });
    }
}
