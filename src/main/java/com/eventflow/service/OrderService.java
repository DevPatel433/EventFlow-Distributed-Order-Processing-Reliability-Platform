package com.eventflow.service;

import com.eventflow.api.ApiExceptions.IdempotencyConflictException;
import com.eventflow.api.ApiExceptions.OrderNotFoundException;
import com.eventflow.api.ApiExceptions.UnknownSkuException;
import com.eventflow.api.CreateOrderRequest;
import com.eventflow.api.OrderResponse;
import com.eventflow.domain.InventoryItem;
import com.eventflow.domain.InventoryRepository;
import com.eventflow.domain.Order;
import com.eventflow.domain.OrderRepository;
import com.eventflow.messaging.Destination;
import com.eventflow.messaging.EventType;
import com.eventflow.messaging.OutboxService;
import io.micrometer.core.instrument.MeterRegistry;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class OrderService {

    public record CreateResult(OrderResponse order, boolean created) {}

    private final OrderRepository orders;
    private final InventoryRepository inventory;
    private final OutboxService outbox;
    private final OrderStatusCache cache;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final MeterRegistry metrics;

    public OrderService(OrderRepository orders, InventoryRepository inventory, OutboxService outbox,
                        OrderStatusCache cache, TransactionTemplate tx, Clock clock, MeterRegistry metrics) {
        this.orders = orders;
        this.inventory = inventory;
        this.outbox = outbox;
        this.cache = cache;
        this.tx = tx;
        this.clock = clock;
        this.metrics = metrics;
    }

    /**
     * Idempotent create. Same (customer, Idempotency-Key, body) always yields the same order:
     *  1. fast path: key already seen -> return the original order;
     *  2. otherwise insert. If a concurrent request inserted first, the DB unique constraint rejects
     *     us and we return the winner's order. The database, not application code, is the arbiter.
     * The order row and its ORDER_CREATED outbox event commit atomically.
     */
    public CreateResult create(String customerId, String idempotencyKey, CreateOrderRequest request, String correlationId) {
        String hash = hash(request);

        var existing = orders.findByCustomerIdAndIdempotencyKey(customerId, idempotencyKey);
        if (existing.isPresent()) {
            return replay(existing.get(), hash);
        }
        try {
            OrderResponse created = tx.execute(status -> insert(customerId, idempotencyKey, hash, request, correlationId));
            metrics.counter("eventflow.orders.created").increment();
            return new CreateResult(created, true);
        } catch (DataIntegrityViolationException raced) {
            var winner = orders.findByCustomerIdAndIdempotencyKey(customerId, idempotencyKey)
                    .orElseThrow(() -> raced);
            return replay(winner, hash);
        }
    }

    private CreateResult replay(Order existing, String hash) {
        if (!existing.getRequestHash().equals(hash)) {
            throw new IdempotencyConflictException();
        }
        metrics.counter("eventflow.orders.duplicate").increment();
        return new CreateResult(OrderResponse.from(existing), false);
    }

    private OrderResponse insert(String customerId, String key, String hash, CreateOrderRequest request, String correlationId) {
        Map<String, Integer> quantities = aggregate(request);
        Map<String, InventoryItem> catalog = inventory.findAllById(quantities.keySet()).stream()
                .collect(Collectors.toMap(InventoryItem::getSku, i -> i));
        var unknown = new TreeSet<>(quantities.keySet());
        unknown.removeAll(catalog.keySet());
        if (!unknown.isEmpty()) {
            throw new UnknownSkuException(unknown);
        }

        Order order = Order.create(customerId, key, hash, correlationId, clock.instant());
        quantities.forEach((sku, qty) -> order.addItem(sku, qty, catalog.get(sku).getUnitPrice()));
        orders.saveAndFlush(order);
        outbox.enqueue(Destination.INVENTORY, EventType.ORDER_CREATED, order.getId(), correlationId);
        return OrderResponse.from(order);
    }

    @Transactional(readOnly = true)
    public OrderResponse get(UUID id) {
        var cached = cache.get(id);
        if (cached.isPresent()) {
            return cached.get();
        }
        OrderResponse fresh = orders.findWithItemsById(id).map(OrderResponse::from)
                .orElseThrow(() -> new OrderNotFoundException(id));
        cache.put(fresh);
        return fresh;
    }

    @Transactional(readOnly = true)
    public List<OrderResponse> listForCustomer(String customerId) {
        return orders.findTop50ByCustomerIdOrderByCreatedAtDesc(customerId).stream().map(OrderResponse::from).toList();
    }

    /** Merge duplicate SKUs so {a x1, a x2} and {a x3} are the same request. */
    private static Map<String, Integer> aggregate(CreateOrderRequest request) {
        Map<String, Integer> m = new TreeMap<>();
        request.items().forEach(i -> m.merge(i.sku(), i.quantity(), Integer::sum));
        return m;
    }

    static String hash(CreateOrderRequest request) {
        String canonical = aggregate(request).entrySet().stream()
                .map(e -> e.getKey() + ":" + e.getValue()).collect(Collectors.joining(";"));
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
