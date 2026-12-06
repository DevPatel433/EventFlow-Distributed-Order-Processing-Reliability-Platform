package com.eventflow.messaging;

import com.eventflow.config.EventFlowProperties.Queues;

/** Logical queue an event is routed to. Each destination has its own SQS queue and dead-letter queue. */
public enum Destination {
    INVENTORY, PAYMENT, NOTIFICATION;

    public String queueName(Queues queues) {
        return switch (this) {
            case INVENTORY -> queues.inventory();
            case PAYMENT -> queues.payment();
            case NOTIFICATION -> queues.notification();
        };
    }
}
