package com.scalable.task_manager_service.messaging;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.scalable.task_manager_service.config.AppProperties;
import com.scalable.shared.message.TaskMessage;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.SendMessageRequest;
import tools.jackson.databind.json.JsonMapper;

/**
 * Publishes new message to the tasks queue.
 */
@Component
@RequiredArgsConstructor
public class TaskQueueProducer {

    private final SqsClient sqsClient;
    private final AppProperties appProperties;
    private final JsonMapper jsonMapper;

    /**
     * Sends a message to SQS.
     */
    public void publish(TaskMessage taskMessage) {
        String body = jsonMapper.writeValueAsString(taskMessage);
        sqsClient.sendMessage(SendMessageRequest.builder()
                .queueUrl(appProperties.getSqs().getTasksQueueUrl())
                .messageBody(body)
                .build());
    }
}
