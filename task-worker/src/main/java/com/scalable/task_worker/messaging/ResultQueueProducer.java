package com.scalable.task_worker.messaging;

import com.scalable.shared.message.TaskResultMessage;
import com.scalable.task_worker.config.AppProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.SendMessageRequest;
import tools.jackson.databind.json.JsonMapper;

@Component
@RequiredArgsConstructor
public class ResultQueueProducer {

    private final SqsClient sqsClient;
    private final AppProperties appProperties;
    private final JsonMapper jsonMapper;

    public void publish(TaskResultMessage resultMessage) {
        String body = jsonMapper.writeValueAsString(resultMessage);
        sqsClient.sendMessage(SendMessageRequest.builder()
                .queueUrl(appProperties.getSqs().getResultsQueueUrl())
                .messageBody(body)
                .build());
    }
}
