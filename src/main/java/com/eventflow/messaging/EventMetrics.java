package com.eventflow.messaging;

import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

@Component
public class EventMetrics {

    private final MeterRegistry registry;

    public EventMetrics(MeterRegistry registry) {
        this.registry = registry;
    }

    /** result: processed | duplicate | skipped | failed */
    public void record(String consumer, String result) {
        registry.counter("eventflow.events.processed", "consumer", consumer, "result", result).increment();
    }
}
