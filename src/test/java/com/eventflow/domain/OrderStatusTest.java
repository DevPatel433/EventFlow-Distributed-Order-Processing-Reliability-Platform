package com.eventflow.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.EnumSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

class OrderStatusTest {

    @Test
    void happyPathIsAllowed() {
        assertThat(OrderStatus.PENDING.canTransitionTo(OrderStatus.INVENTORY_RESERVED)).isTrue();
        assertThat(OrderStatus.INVENTORY_RESERVED.canTransitionTo(OrderStatus.CONFIRMED)).isTrue();
    }

    @Test
    void failurePathsAreAllowed() {
        assertThat(OrderStatus.PENDING.canTransitionTo(OrderStatus.REJECTED)).isTrue();
        assertThat(OrderStatus.INVENTORY_RESERVED.canTransitionTo(OrderStatus.PAYMENT_FAILED)).isTrue();
    }

    @Test
    void cannotSkipInventoryOrConfirmWithoutPayment() {
        assertThat(OrderStatus.PENDING.canTransitionTo(OrderStatus.CONFIRMED)).isFalse();
        assertThat(OrderStatus.PENDING.canTransitionTo(OrderStatus.PAYMENT_FAILED)).isFalse();
        assertThat(OrderStatus.INVENTORY_RESERVED.canTransitionTo(OrderStatus.REJECTED)).isFalse();
    }

    @Test
    void terminalStatesAllowNoTransitions() {
        Set<OrderStatus> terminal = EnumSet.of(OrderStatus.CONFIRMED, OrderStatus.REJECTED, OrderStatus.PAYMENT_FAILED);
        for (OrderStatus from : terminal) {
            assertThat(from.isTerminal()).isTrue();
            for (OrderStatus to : OrderStatus.values()) {
                assertThat(from.canTransitionTo(to)).as("%s -> %s", from, to).isFalse();
            }
        }
    }

    @Test
    void orderRejectsIllegalTransition() {
        var order = Order.create("alice", "key-12345", "hash", "corr", java.time.Instant.now());
        order.transitionTo(OrderStatus.INVENTORY_RESERVED, null, java.time.Instant.now());
        order.transitionTo(OrderStatus.CONFIRMED, null, java.time.Instant.now());
        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateTransitionException.class,
                () -> order.transitionTo(OrderStatus.PENDING, null, java.time.Instant.now()));
    }
}
