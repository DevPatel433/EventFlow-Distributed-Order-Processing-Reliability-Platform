package com.eventflow.messaging;

import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.sqs.SqsClient;

@Component
public class SqsPublisher {

    private final SqsClient sqs;
    private final QueueRegistry registry;

    public SqsPublisher(SqsClient sqs, QueueRegistry registry) {
        this.sqs = sqs;
        this.registry = registry;
    }

    public void send(Destination destination, String body) {
        String url = registry.get(destination).url();
        sqs.sendMessage(r -> r.queueUrl(url).messageBody(body));
    }
}
