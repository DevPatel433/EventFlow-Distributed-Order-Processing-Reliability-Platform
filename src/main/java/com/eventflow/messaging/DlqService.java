package com.eventflow.messaging;

import java.util.EnumMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.Message;
import software.amazon.awssdk.services.sqs.model.QueueAttributeName;

/**
 * Dead-letter queue operations for operators: inspect depth, and redrive messages to the source
 * queue after the underlying fault is fixed. Redriving is safe because consumers are idempotent.
 */
@Service
public class DlqService {

    private static final Logger log = LoggerFactory.getLogger(DlqService.class);

    private final SqsClient sqs;
    private final QueueRegistry registry;

    public DlqService(SqsClient sqs, QueueRegistry registry) {
        this.sqs = sqs;
        this.registry = registry;
    }

    public Map<Destination, Long> depths() {
        Map<Destination, Long> result = new EnumMap<>(Destination.class);
        for (Destination d : Destination.values()) {
            String dlqUrl = registry.get(d).dlqUrl();
            String n = sqs.getQueueAttributes(r -> r.queueUrl(dlqUrl)
                            .attributeNames(QueueAttributeName.APPROXIMATE_NUMBER_OF_MESSAGES))
                    .attributes().get(QueueAttributeName.APPROXIMATE_NUMBER_OF_MESSAGES);
            result.put(d, n == null ? 0L : Long.parseLong(n));
        }
        return result;
    }

    /** Moves up to {@code max} messages from the DLQ back to the main queue. */
    public int redrive(Destination destination, int max) {
        var info = registry.get(destination);
        int moved = 0;
        while (moved < max) {
            var batch = sqs.receiveMessage(r -> r.queueUrl(info.dlqUrl()).maxNumberOfMessages(10).waitTimeSeconds(1)).messages();
            if (batch.isEmpty()) {
                break;
            }
            for (Message m : batch) {
                sqs.sendMessage(r -> r.queueUrl(info.url()).messageBody(m.body()));
                sqs.deleteMessage(r -> r.queueUrl(info.dlqUrl()).receiptHandle(m.receiptHandle()));
                moved++;
            }
        }
        log.info("Redrove {} message(s) from {} to {}", moved, info.dlqName(), info.name());
        return moved;
    }
}
