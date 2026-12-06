package com.eventflow.worker;

import com.eventflow.domain.InventoryItem;
import com.eventflow.domain.InventoryRepository;
import com.eventflow.domain.InventoryReservation;
import com.eventflow.domain.InventoryReservationRepository;
import com.eventflow.domain.Order;
import com.eventflow.domain.OrderRepository;
import com.eventflow.domain.OrderStatus;
import com.eventflow.domain.ReservationStatus;
import com.eventflow.messaging.Destination;
import com.eventflow.messaging.EventEnvelope;
import com.eventflow.messaging.EventHandler;
import com.eventflow.messaging.EventMetrics;
import com.eventflow.messaging.EventType;
import com.eventflow.messaging.OutboxService;
import com.eventflow.messaging.ProcessedEventStore;
import com.eventflow.service.OrderStatusCache;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Owns stock. Handles ORDER_CREATED (reserve), PAYMENT_SUCCEEDED (commit), PAYMENT_FAILED (release).
 *
 * Overselling is prevented in three layers:
 *  1. optimistic locking (@Version) on the inventory row: concurrent reservers cannot both win;
 *  2. a retry loop that re-reads fresh stock when a conflict is detected;
 *  3. DB CHECK (available >= 0) as the last line of defence.
 */
@Component
public class InventoryWorker implements EventHandler {

    static final String NAME = "inventory";
    private static final int MAX_LOCK_ATTEMPTS = 5;
    private static final Logger log = LoggerFactory.getLogger(InventoryWorker.class);

    private final OrderRepository orders;
    private final InventoryRepository inventory;
    private final InventoryReservationRepository reservations;
    private final OutboxService outbox;
    private final ProcessedEventStore processed;
    private final OrderStatusCache cache;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final EventMetrics metrics;
    private final Counter conflicts;

    public InventoryWorker(OrderRepository orders, InventoryRepository inventory,
                           InventoryReservationRepository reservations, OutboxService outbox,
                           ProcessedEventStore processed, OrderStatusCache cache, TransactionTemplate tx,
                           Clock clock, EventMetrics metrics, MeterRegistry registry) {
        this.orders = orders;
        this.inventory = inventory;
        this.reservations = reservations;
        this.outbox = outbox;
        this.processed = processed;
        this.cache = cache;
        this.tx = tx;
        this.clock = clock;
        this.metrics = metrics;
        this.conflicts = registry.counter("eventflow.inventory.reservation.conflicts");
    }

    @Override public String name() { return NAME; }
    @Override public Destination destination() { return Destination.INVENTORY; }

    @Override
    public void handle(EventEnvelope event) {
        for (int attempt = 1; ; attempt++) {
            try {
                tx.executeWithoutResult(status -> process(event));
                return;
            } catch (OptimisticLockingFailureException conflict) {
                conflicts.increment();
                if (attempt >= MAX_LOCK_ATTEMPTS) {
                    throw conflict; // let SQS retry with backoff
                }
                sleepQuietly(ThreadLocalRandom.current().nextLong(5, 25L * attempt));
            }
        }
    }

    private void process(EventEnvelope event) {
        if (!processed.markIfFirst(NAME, event.eventId())) {
            metrics.record(NAME, "duplicate");
            return;
        }
        switch (event.type()) {
            case ORDER_CREATED -> reserve(event);
            case PAYMENT_SUCCEEDED -> settle(event, true);
            case PAYMENT_FAILED -> settle(event, false);
            default -> log.warn("Inventory worker ignoring event type {}", event.type());
        }
    }

    private void reserve(EventEnvelope event) {
        Order order = orders.findWithItemsById(event.orderId())
                .orElseThrow(() -> new IllegalStateException("Order not found: " + event.orderId()));
        if (order.getStatus() != OrderStatus.PENDING) { // state guard: stale/replayed event
            metrics.record(NAME, "skipped");
            return;
        }
        Map<String, Integer> required = new TreeMap<>();
        order.getItems().forEach(i -> required.merge(i.getSku(), i.getQuantity(), Integer::sum));
        Map<String, InventoryItem> stock = inventory.findAllById(required.keySet()).stream()
                .collect(Collectors.toMap(InventoryItem::getSku, i -> i));

        String shortage = required.entrySet().stream()
                .filter(e -> {
                    InventoryItem item = stock.get(e.getKey());
                    return item == null || !item.canReserve(e.getValue());
                })
                .map(Map.Entry::getKey)
                .collect(Collectors.joining(", "));

        var now = clock.instant();
        if (shortage.isEmpty()) {
            required.forEach((sku, qty) -> {
                stock.get(sku).reserve(qty);
                reservations.save(new InventoryReservation(order.getId(), sku, qty, now));
            });
            order.transitionTo(OrderStatus.INVENTORY_RESERVED, null, now);
            outbox.enqueue(Destination.PAYMENT, EventType.INVENTORY_RESERVED, order.getId(), event.correlationId());
        } else {
            order.transitionTo(OrderStatus.REJECTED, "Insufficient stock for: " + shortage, now);
            outbox.enqueue(Destination.NOTIFICATION, EventType.ORDER_REJECTED, order.getId(), event.correlationId());
        }
        cache.evictAfterCommit(order.getId());
        metrics.record(NAME, "processed");
    }

    /** commit = payment succeeded (stock sold); otherwise release back to available. */
    private void settle(EventEnvelope event, boolean commit) {
        List<InventoryReservation> open = reservations.findByOrderId(event.orderId()).stream()
                .filter(r -> r.getStatus() == ReservationStatus.RESERVED).toList();
        if (open.isEmpty()) {
            metrics.record(NAME, "skipped");
            return;
        }
        Map<String, InventoryItem> stock = inventory.findAllById(open.stream().map(InventoryReservation::getSku).toList())
                .stream().collect(Collectors.toMap(InventoryItem::getSku, i -> i));
        var now = clock.instant();
        for (InventoryReservation r : open) {
            InventoryItem item = stock.get(r.getSku());
            if (commit) {
                item.commit(r.getQuantity());
                r.markCommitted(now);
            } else {
                item.release(r.getQuantity());
                r.markReleased(now);
            }
        }
        metrics.record(NAME, "processed");
    }

    private static void sleepQuietly(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
