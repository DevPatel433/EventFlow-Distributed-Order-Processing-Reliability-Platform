package com.eventflow.worker;

import com.eventflow.config.EventFlowProperties;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.stereotype.Component;

/** Runtime-adjustable failure injection for the payment simulator (used for resilience demos and tests). */
@Component
public class ChaosSettings {

    public record Settings(double declineRate, double transientErrorRate) {}

    private final AtomicReference<Settings> current;

    public ChaosSettings(EventFlowProperties props) {
        current = new AtomicReference<>(new Settings(props.payment().declineRate(), props.payment().transientErrorRate()));
    }

    public Settings get() { return current.get(); }

    public void set(Settings settings) { current.set(settings); }
}
