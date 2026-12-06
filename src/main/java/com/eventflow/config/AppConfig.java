package com.eventflow.config;

import com.eventflow.domain.OutboxEventRepository;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.net.URI;
import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.sqs.SqsClient;

@Configuration
public class AppConfig {

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    @Bean(destroyMethod = "close")
    SqsClient sqsClient(EventFlowProperties props) {
        var builder = SqsClient.builder().region(Region.of(props.aws().region()));
        if (props.aws().hasEndpointOverride()) {
            // LocalStack / test containers: dummy credentials. In AWS the default provider chain (task role) is used.
            builder.endpointOverride(URI.create(props.aws().endpoint()))
                   .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create("test", "test")));
        }
        return builder.build();
    }

    /** Backlog of events saved but not yet published to SQS. Alert on this staying > 0. */
    @Bean
    Gauge outboxPendingGauge(MeterRegistry registry, OutboxEventRepository outbox) {
        return Gauge.builder("eventflow.outbox.pending", outbox, OutboxEventRepository::countByPublishedAtIsNull)
                .description("Outbox events not yet published")
                .register(registry);
    }
}
