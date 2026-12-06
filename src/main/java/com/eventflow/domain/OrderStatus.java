package com.eventflow.domain;

/**
 * Order lifecycle. Every status change goes through {@link #canTransitionTo}, so an illegal
 * transition (e.g. CONFIRMED -> PENDING) fails loudly instead of corrupting state.
 *
 * <pre>
 * PENDING --> INVENTORY_RESERVED --> CONFIRMED
 *    |                |
 *    v                v
 * REJECTED       PAYMENT_FAILED
 * </pre>
 */
public enum OrderStatus {
    PENDING,
    INVENTORY_RESERVED,
    CONFIRMED,
    REJECTED,
    PAYMENT_FAILED;

    public boolean canTransitionTo(OrderStatus next) {
        return switch (this) {
            case PENDING -> next == INVENTORY_RESERVED || next == REJECTED;
            case INVENTORY_RESERVED -> next == CONFIRMED || next == PAYMENT_FAILED;
            case CONFIRMED, REJECTED, PAYMENT_FAILED -> false;
        };
    }

    public boolean isTerminal() {
        return this == CONFIRMED || this == REJECTED || this == PAYMENT_FAILED;
    }
}
