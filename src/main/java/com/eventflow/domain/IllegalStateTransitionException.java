package com.eventflow.domain;

public class IllegalStateTransitionException extends RuntimeException {
    public IllegalStateTransitionException(OrderStatus from, OrderStatus to) {
        super("Illegal order transition " + from + " -> " + to);
    }
}
