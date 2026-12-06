package com.eventflow.config;

import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "eventflow")
public record EventFlowProperties(Aws aws, Sqs sqs, Outbox outbox, Payment payment, Recovery recovery, Security security) {

    public record Aws(String region, String endpoint) {
        public boolean hasEndpointOverride() {
            return endpoint != null && !endpoint.isBlank();
        }
    }

    public record Sqs(boolean autoCreate, boolean consumersEnabled, int consumerThreads, int waitSeconds,
                      int maxReceiveCount, int visibilityTimeoutSeconds,
                      Duration retryBaseDelay, Duration retryMaxDelay, Queues queues) {}

    public record Queues(String inventory, String payment, String notification) {}

    public record Outbox(long pollIntervalMs, int batchSize) {}

    public record Payment(double declineRate, double transientErrorRate) {}

    public record Recovery(Duration stuckAfter, long scanIntervalMs) {}

    public record Security(List<User> users) {
        public record User(String username, String password, String role) {}
    }
}
