package com.eventflow.messaging;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.Message;
import software.amazon.awssdk.services.sqs.model.MessageSystemAttributeName;

/**
 * One long-polling consumer loop for one queue. Success -> delete the message. Failure -> leave it
 * and extend its visibility timeout by an exponential backoff, so SQS redelivers it later. After
 * maxReceiveCount deliveries SQS itself moves it to the dead-letter queue (redrive policy).
 */
final class QueueConsumer implements Runnable {

    private static final Logger log = LoggerFactory.getLogger(QueueConsumer.class);

    private final SqsClient sqs;
    private final String queueUrl;
    private final EventHandler handler;
    private final ObjectMapper mapper;
    private final BackoffPolicy backoff;
    private final EventMetrics metrics;
    private final int waitSeconds;
    private volatile boolean running = true;

    QueueConsumer(SqsClient sqs, String queueUrl, EventHandler handler, ObjectMapper mapper,
                  BackoffPolicy backoff, EventMetrics metrics, int waitSeconds) {
        this.sqs = sqs;
        this.queueUrl = queueUrl;
        this.handler = handler;
        this.mapper = mapper;
        this.backoff = backoff;
        this.metrics = metrics;
        this.waitSeconds = waitSeconds;
    }

    void stop() {
        running = false;
    }

    @Override
    public void run() {
        log.info("Consumer '{}' started on {}", handler.name(), queueUrl);
        while (running) {
            try {
                var response = sqs.receiveMessage(r -> r.queueUrl(queueUrl)
                        .maxNumberOfMessages(10)
                        .waitTimeSeconds(waitSeconds)
                        .messageSystemAttributeNames(MessageSystemAttributeName.APPROXIMATE_RECEIVE_COUNT));
                for (Message message : response.messages()) {
                    process(message);
                }
            } catch (Exception e) {
                if (running) {
                    log.error("Consumer '{}' poll failed; backing off", handler.name(), e);
                    sleepQuietly(2000);
                }
            }
        }
        log.info("Consumer '{}' stopped", handler.name());
    }

    private void process(Message message) {
        try {
            EventEnvelope event = mapper.readValue(message.body(), EventEnvelope.class);
            MDC.put("correlationId", String.valueOf(event.correlationId()));
            handler.handle(event);
            sqs.deleteMessage(r -> r.queueUrl(queueUrl).receiptHandle(message.receiptHandle()));
        } catch (Exception e) {
            int receiveCount = parseReceiveCount(message);
            int delay = backoff.delaySeconds(receiveCount);
            metrics.record(handler.name(), "failed");
            log.warn("Consumer '{}' failed (delivery #{}); retry in {}s", handler.name(), receiveCount, delay, e);
            try {
                sqs.changeMessageVisibility(r -> r.queueUrl(queueUrl)
                        .receiptHandle(message.receiptHandle()).visibilityTimeout(delay));
            } catch (Exception inner) {
                log.warn("Could not extend visibility; default timeout applies", inner);
            }
        } finally {
            MDC.remove("correlationId");
        }
    }

    private static int parseReceiveCount(Message message) {
        String v = message.attributes().get(MessageSystemAttributeName.APPROXIMATE_RECEIVE_COUNT);
        try {
            return v == null ? 1 : Integer.parseInt(v);
        } catch (NumberFormatException e) {
            return 1;
        }
    }

    private static void sleepQuietly(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
