package com.eventflow.api;

import com.eventflow.config.CorrelationIdFilter;
import com.eventflow.service.OrderService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import java.net.URI;
import java.util.List;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/orders")
@Validated
public class OrderController {

    private final OrderService orderService;

    public OrderController(OrderService orderService) {
        this.orderService = orderService;
    }

    /**
     * Submit an order. Requires an Idempotency-Key header: retrying with the same key (e.g. after a
     * timeout) returns the original order (200 + Idempotent-Replayed) instead of creating a second one.
     */
    @PostMapping
    public ResponseEntity<OrderResponse> create(
            @RequestHeader("Idempotency-Key") @Size(min = 8, max = 128) String idempotencyKey,
            @Valid @RequestBody CreateOrderRequest request,
            Authentication auth) {
        var result = orderService.create(auth.getName(), idempotencyKey, request, MDC.get(CorrelationIdFilter.MDC_KEY));
        if (result.created()) {
            return ResponseEntity.created(URI.create("/api/v1/orders/" + result.order().id())).body(result.order());
        }
        return ResponseEntity.ok().header("Idempotent-Replayed", "true").body(result.order());
    }

    @GetMapping("/{id}")
    public OrderResponse get(@PathVariable UUID id, Authentication auth) {
        OrderResponse order = orderService.get(id);
        boolean admin = auth.getAuthorities().stream().anyMatch(a -> a.getAuthority().equals("ROLE_ADMIN"));
        if (!admin && !order.customerId().equals(auth.getName())) {
            throw new ApiExceptions.OrderNotFoundException(id); // do not reveal other customers' orders exist
        }
        return order;
    }

    @GetMapping
    public List<OrderResponse> list(Authentication auth) {
        return orderService.listForCustomer(auth.getName());
    }
}
