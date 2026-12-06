package com.eventflow.messaging;

public enum EventType {
    ORDER_CREATED,        // -> inventory: try to reserve stock
    INVENTORY_RESERVED,   // -> payment:   charge the customer
    ORDER_REJECTED,       // -> notification: out of stock
    PAYMENT_SUCCEEDED,    // -> inventory (commit reservation), notification
    PAYMENT_FAILED        // -> inventory (release reservation), notification
}
