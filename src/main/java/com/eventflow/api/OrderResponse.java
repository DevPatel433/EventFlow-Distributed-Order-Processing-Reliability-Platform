package com.eventflow.api;

import com.eventflow.domain.Order;
import com.eventflow.domain.OrderStatus;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record OrderResponse(UUID id, String customerId, OrderStatus status, BigDecimal totalAmount,
                            String failureReason, List<Item> items, Instant createdAt, Instant updatedAt) {

    public record Item(String sku, int quantity, BigDecimal unitPrice) {}

    public static OrderResponse from(Order o) {
        return new OrderResponse(o.getId(), o.getCustomerId(), o.getStatus(), o.getTotalAmount(),
                o.getFailureReason(),
                o.getItems().stream().map(i -> new Item(i.getSku(), i.getQuantity(), i.getUnitPrice())).toList(),
                o.getCreatedAt(), o.getUpdatedAt());
    }
}
