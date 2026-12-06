package com.eventflow.api;

import java.util.Set;
import java.util.UUID;

public final class ApiExceptions {
    private ApiExceptions() {}

    public static class OrderNotFoundException extends RuntimeException {
        public OrderNotFoundException(UUID id) { super("Order " + id + " not found"); }
    }

    public static class UnknownSkuException extends RuntimeException {
        public UnknownSkuException(Set<String> skus) { super("Unknown SKU(s): " + String.join(", ", skus)); }
    }

    public static class IdempotencyConflictException extends RuntimeException {
        public IdempotencyConflictException() {
            super("Idempotency-Key was already used with a different request body");
        }
    }
}
