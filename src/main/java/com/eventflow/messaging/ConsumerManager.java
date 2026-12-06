package com.eventflow.messaging;

import com.eventflow.config.EventFlowProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.sqs.SqsClient;

/**
 * Starts consumer threads after the app is ready and, on shutdown, stops polling and waits for
 * in-flight messages to finish BEFORE the database pool closes (SmartLifecycle runs stop() early).
 * Set eventflow.sqs.consumers-enabled=false to run an API-only instance.
 */
@Component
@ConditionalOnProperty(name = "eventflow.sqs.consumers-enabled", havingValue = "true", matchIfMissing = true)
public class ConsumerManager implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(ConsumerManager.class);
    private static final long JOIN_TIMEOUT_MS = 30_000;

    private final SqsClient sqs;
    private final QueueRegistry registry;
    private final List<EventHandler> handlers;
    private final ObjectMapper mapper;
    private final EventMetrics metrics;
    private final EventFlowProperties props;
    private final List<QueueConsumer> consumers = new ArrayList<>();
    private final List<Thread> threads = new ArrayList<>();
    private volatile boolean running;

    public ConsumerManager(SqsClient sqs, QueueRegistry registry, List<EventHandler> handlers,
                           ObjectMapper mapper, EventMetrics metrics, EventFlowProperties props) {
        this.sqs = sqs;
        this.registry = registry;
        this.handlers = handlers;
        this.mapper = mapper;
        this.metrics = metrics;
        this.props = props;
    }

    @Override
    public synchronized void start() {
        var backoff = new BackoffPolicy(props.sqs().retryBaseDelay(), props.sqs().retryMaxDelay(),
                () -> ThreadLocalRandom.current().nextDouble());
        for (EventHandler handler : handlers) {
            String url = registry.get(handler.destination()).url();
            for (int i = 0; i < props.sqs().consumerThreads(); i++) {
                var consumer = new QueueConsumer(sqs, url, handler, mapper, backoff, metrics, props.sqs().waitSeconds());
                consumers.add(consumer);
                threads.add(Thread.ofPlatform().name("consumer-" + handler.name() + "-" + i).start(consumer));
            }
        }
        running = true;
    }

    @Override
    public synchronized void stop() {
        log.info("Stopping {} consumer threads (draining in-flight messages)", threads.size());
        consumers.forEach(QueueConsumer::stop);
        for (Thread t : threads) {
            try {
                t.join(JOIN_TIMEOUT_MS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        consumers.clear();
        threads.clear();
        running = false;
    }

    @Override
    public boolean isRunning() {
        return running;
    }
}
