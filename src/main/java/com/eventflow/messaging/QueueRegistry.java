package com.eventflow.messaging;

import com.eventflow.config.EventFlowProperties;
import java.util.EnumMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.QueueAttributeName;

/** Resolves (and in dev, creates) each queue and its dead-letter queue at startup; fails fast if SQS is unreachable. */
@Component
public class QueueRegistry {

    public record QueueInfo(String name, String url, String dlqName, String dlqUrl) {}

    private static final Logger log = LoggerFactory.getLogger(QueueRegistry.class);
    private final Map<Destination, QueueInfo> queues = new EnumMap<>(Destination.class);

    public QueueRegistry(SqsClient sqs, EventFlowProperties props) {
        for (Destination d : Destination.values()) {
            String name = d.queueName(props.sqs().queues());
            String dlqName = name + "-dlq";
            QueueInfo info = props.sqs().autoCreate()
                    ? provision(sqs, props, name, dlqName)
                    : lookup(sqs, name, dlqName);
            queues.put(d, info);
            log.info("Queue for {} -> {} (DLQ {})", d, info.url(), info.dlqUrl());
        }
    }

    public QueueInfo get(Destination d) {
        return queues.get(d);
    }

    private static QueueInfo provision(SqsClient sqs, EventFlowProperties props, String name, String dlqName) {
        final String dlqUrl = sqs.createQueue(r -> r.queueName(dlqName)).queueUrl();
        final String dlqArn = sqs.getQueueAttributes(r -> r.queueUrl(dlqUrl).attributeNames(QueueAttributeName.QUEUE_ARN))
                .attributes().get(QueueAttributeName.QUEUE_ARN);
        final String redrive = "{\"deadLetterTargetArn\":\"%s\",\"maxReceiveCount\":%d}"
                .formatted(dlqArn, props.sqs().maxReceiveCount());
        final String url = sqs.createQueue(r -> r.queueName(name).attributes(Map.of(
                QueueAttributeName.REDRIVE_POLICY, redrive,
                QueueAttributeName.VISIBILITY_TIMEOUT, String.valueOf(props.sqs().visibilityTimeoutSeconds())))).queueUrl();
        return new QueueInfo(name, url, dlqName, dlqUrl);
    }

    private static QueueInfo lookup(SqsClient sqs, String name, String dlqName) {
        String url = sqs.getQueueUrl(r -> r.queueName(name)).queueUrl();
        String dlqUrl = sqs.getQueueUrl(r -> r.queueName(dlqName)).queueUrl();
        return new QueueInfo(name, url, dlqName, dlqUrl);
    }
}
