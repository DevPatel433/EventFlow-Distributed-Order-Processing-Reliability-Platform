package com.eventflow.worker;

import java.math.BigDecimal;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.stereotype.Component;

/**
 * Simulated payment provider.
 *  - Declines are deterministic per order (retries of the same order get the same answer).
 *  - Transient errors are random per call (simulates timeouts/5xx; the message is retried with backoff).
 */
@Component
public class PaymentGateway {

    public record Result(boolean approved, String reason) {}

    public static class GatewayUnavailableException extends RuntimeException {
        public GatewayUnavailableException() { super("Payment gateway temporarily unavailable"); }
    }

    private final ChaosSettings chaos;

    public PaymentGateway(ChaosSettings chaos) {
        this.chaos = chaos;
    }

    public Result charge(UUID orderId, BigDecimal amount) {
        var s = chaos.get();
        if (ThreadLocalRandom.current().nextDouble() < s.transientErrorRate()) {
            throw new GatewayUnavailableException();
        }
        double bucket = (orderId.getLeastSignificantBits() & 0xFFFFFFL) / (double) 0x1000000L; // [0,1)
        if (bucket < s.declineRate()) {
            return new Result(false, "Card declined");
        }
        return new Result(true, null);
    }
}
