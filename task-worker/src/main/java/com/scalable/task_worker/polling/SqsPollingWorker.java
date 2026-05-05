package com.scalable.task_worker.polling;

import com.scalable.shared.message.TaskMessage;
import com.scalable.shared.message.TaskResultMessage;
import com.scalable.shared.model.TaskStatus;
import com.scalable.shared.model.TaskType;
import com.scalable.task_worker.config.AppProperties;
import com.scalable.task_worker.handler.TaskHandler;
import com.scalable.task_worker.messaging.ResultQueueProducer;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.DeleteMessageRequest;
import software.amazon.awssdk.services.sqs.model.Message;
import software.amazon.awssdk.services.sqs.model.ReceiveMessageRequest;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Map;

/**
 * Polls task queue, delegates processing, and emits results.
 */
@Component
@RequiredArgsConstructor
public class SqsPollingWorker {

    private static final Logger log = LoggerFactory.getLogger(SqsPollingWorker.class);

    private final SqsClient sqsClient;
    private final AppProperties appProperties;
    private final JsonMapper jsonMapper;
    private final ResultQueueProducer resultQueueProducer;
    private final List<TaskHandler> handlers;
    private final Map<TaskType, TaskHandler> handlersByType;

    @PostConstruct
    void initHandler(){
        handlers.forEach((taskHandler -> handlersByType.put(taskHandler.supportedType(),taskHandler)));
    }
    /**
     * Long-polls tasks queue for new work.
     */
    @Scheduled(fixedDelayString = "${app.sqs.poll-interval-ms:2000}")
    public void poll() {
        ReceiveMessageRequest request = ReceiveMessageRequest.builder()
                .queueUrl(appProperties.getSqs().getTasksQueueUrl())
                .maxNumberOfMessages(10)
                .waitTimeSeconds(10)
                .visibilityTimeout(30)
                .build();

        List<Message> messages = sqsClient.receiveMessage(request).messages();
        for (Message message : messages) {
            process(message);
        }
    }

    private void process(Message message) {
        try {
            TaskMessage taskMessage = jsonMapper.readValue(message.body(), TaskMessage.class);
            TaskHandler handler = handlersByType.get(taskMessage.getType());

            if (handler == null) {
                throw new IllegalArgumentException("No handler found for task type: " + taskMessage.getType());
            }

            JsonNode result = handler.handle(taskMessage.getPayload());

            resultQueueProducer.publish(TaskResultMessage.builder()
                    .taskId(taskMessage.getTaskId())
                    .status(TaskStatus.COMPLETED)
                    .result(result)
                    .errorMessage("")
                    .build());

            sqsClient.deleteMessage(DeleteMessageRequest.builder()
                    .queueUrl(appProperties.getSqs().getTasksQueueUrl())
                    .receiptHandle(message.receiptHandle())
                    .build());
        } catch (Exception ex) {
            log.error("Task processing failed for message id={}", message.messageId(), ex);

            try {
                TaskMessage original = jsonMapper.readValue(message.body(), TaskMessage.class);
                resultQueueProducer.publish(TaskResultMessage.builder()
                        .taskId(original.getTaskId())
                        .status(TaskStatus.FAILED)
                        .result(null)
                        .errorMessage(ex.getMessage())
                        .build());

                sqsClient.deleteMessage(DeleteMessageRequest.builder()
                        .queueUrl(appProperties.getSqs().getTasksQueueUrl())
                        .receiptHandle(message.receiptHandle())
                        .build());
            } catch (Exception nested) {
                log.error("Failed to publish failure result for message id={}", message.messageId(), nested);
            }
        }
    }
}
