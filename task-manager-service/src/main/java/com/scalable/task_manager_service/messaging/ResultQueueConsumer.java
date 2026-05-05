package com.scalable.task_manager_service.messaging;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.scalable.shared.message.TaskResultMessage;
import com.scalable.task_manager_service.config.AppProperties;
import com.scalable.task_manager_service.repository.TaskRepository;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.DeleteMessageRequest;
import software.amazon.awssdk.services.sqs.model.Message;
import software.amazon.awssdk.services.sqs.model.ReceiveMessageRequest;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;

/**
 * Polls result messages and updates task state in DynamoDB.
 */
@Component
@RequiredArgsConstructor
public class ResultQueueConsumer {

    private static final Logger log = LoggerFactory.getLogger(ResultQueueConsumer.class);

    private final SqsClient sqsClient;
    private final AppProperties appProperties;
    private final TaskRepository taskRepository;
    private final JsonMapper jsonMapper;

    @Scheduled(fixedDelayString = "${app.sqs.results-poll-interval-ms:2000}")
    public void poll() {
        ReceiveMessageRequest request = ReceiveMessageRequest.builder()
                .queueUrl(appProperties.getSqs().getResultsQueueUrl())
                .maxNumberOfMessages(10)
                .waitTimeSeconds(10)
                .visibilityTimeout(30)
                .build();

        List<Message> messages = sqsClient.receiveMessage(request).messages();
        for (Message message : messages) {
            processMessage(message);
        }
    }

    private void processMessage(Message message) {
        try {
            TaskResultMessage result = jsonMapper.readValue(message.body(), TaskResultMessage.class);

            taskRepository.updateResult(
                    result.getTaskId(),
                    result.getStatus(),
                    result.getResult(),
                    result.getErrorMessage()
            );

            sqsClient.deleteMessage(DeleteMessageRequest.builder()
                    .queueUrl(appProperties.getSqs().getResultsQueueUrl())
                    .receiptHandle(message.receiptHandle())
                    .build());
        } catch (Exception ex) {
            log.error("Failed to process result message id={}", message.messageId(), ex);
        }
    }
}
