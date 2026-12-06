package com.eventflow.worker;

import com.eventflow.domain.Notification;
import com.eventflow.domain.NotificationRepository;
import com.eventflow.messaging.Destination;
import com.eventflow.messaging.EventEnvelope;
import com.eventflow.messaging.EventHandler;
import com.eventflow.messaging.EventMetrics;
import com.eventflow.messaging.ProcessedEventStore;
import java.time.Clock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** Records customer-facing order updates (a stand-in for email/SMS/push). */
@Component
public class NotificationWorker implements EventHandler {

    static final String NAME = "notification";
    private static final Logger log = LoggerFactory.getLogger(NotificationWorker.class);

    private final NotificationRepository notifications;
    private final ProcessedEventStore processed;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final EventMetrics metrics;

    public NotificationWorker(NotificationRepository notifications, ProcessedEventStore processed,
                              TransactionTemplate tx, Clock clock, EventMetrics metrics) {
        this.notifications = notifications;
        this.processed = processed;
        this.tx = tx;
        this.clock = clock;
        this.metrics = metrics;
    }

    @Override public String name() { return NAME; }
    @Override public Destination destination() { return Destination.NOTIFICATION; }

    @Override
    public void handle(EventEnvelope event) {
        tx.executeWithoutResult(status -> {
            if (!processed.markIfFirst(NAME, event.eventId())) {
                metrics.record(NAME, "duplicate");
                return;
            }
            String message = switch (event.type()) {
                case ORDER_REJECTED -> "Your order could not be placed: an item is out of stock.";
                case PAYMENT_SUCCEEDED -> "Your order is confirmed. Thank you!";
                case PAYMENT_FAILED -> "Your payment failed, so the order was cancelled.";
                default -> "Your order was updated.";
            };
            notifications.save(new Notification(event.orderId(), event.type().name(), message, clock.instant()));
            log.info("Notification for order {}: {}", event.orderId(), message);
            metrics.record(NAME, "processed");
        });
    }
}
