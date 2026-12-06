package com.eventflow.messaging;

import java.time.Duration;
import java.util.function.DoubleSupplier;

/**
 * Exponential backoff with jitter for SQS redelivery: delay = min(max, base * 2^(attempt-1)),
 * then randomised into [delay/2, delay] so many failing messages do not retry in lock-step
 * (thundering herd against a recovering dependency).
 */
public final class BackoffPolicy {

    private final long baseSeconds;
    private final long maxSeconds;
    private final DoubleSupplier jitter; // returns a value in [0, 1]

    public BackoffPolicy(Duration base, Duration max, DoubleSupplier jitter) {
        if (base.toSeconds() < 1 || max.compareTo(base) < 0) {
            throw new IllegalArgumentException("base must be >= 1s and max >= base");
        }
        this.baseSeconds = base.toSeconds();
        this.maxSeconds = max.toSeconds();
        this.jitter = jitter;
    }

    /** @param receiveCount SQS ApproximateReceiveCount (1 on first delivery) */
    public int delaySeconds(int receiveCount) {
        int attempt = Math.max(1, receiveCount);
        long exponential = baseSeconds * (1L << Math.min(attempt - 1, 30));
        long capped = Math.min(maxSeconds, exponential);
        long half = capped / 2;
        return (int) (half + Math.round((capped - half) * jitter.getAsDouble()));
    }
}
