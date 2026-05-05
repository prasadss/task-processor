package com.scalable.task_worker.polling;

import com.scalable.shared.message.TaskResultMessage;
import com.scalable.shared.model.TaskStatus;
import com.scalable.shared.model.TaskType;
import com.scalable.task_worker.config.AppProperties;
import com.scalable.task_worker.handler.TaskHandler;
import com.scalable.task_worker.messaging.ResultQueueProducer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.DeleteMessageRequest;
import software.amazon.awssdk.services.sqs.model.DeleteMessageResponse;
import software.amazon.awssdk.services.sqs.model.Message;
import software.amazon.awssdk.services.sqs.model.ReceiveMessageRequest;
import software.amazon.awssdk.services.sqs.model.ReceiveMessageResponse;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SqsPollingWorkerTest {

    private static final String QUEUE_URL = "https://sqs.us-east-1.amazonaws.com/test/tasks";

    @Mock private SqsClient sqsClient;
    @Mock private ResultQueueProducer resultQueueProducer;
    @Mock private TaskHandler calculateInterestHandler;

    private final JsonMapper jsonMapper = new JsonMapper();
    private AppProperties appProperties;
    private SqsPollingWorker worker;

    @BeforeEach
    void setUp() {
        appProperties = new AppProperties();
        AppProperties.Sqs sqs = new AppProperties.Sqs();
        sqs.setTasksQueueUrl(QUEUE_URL);
        appProperties.setSqs(sqs);

        Map<TaskType, TaskHandler> handlersByType = new HashMap<>();
        handlersByType.put(TaskType.CALCULATE_INTEREST, calculateInterestHandler);

        worker = new SqsPollingWorker(
                sqsClient, appProperties, jsonMapper, resultQueueProducer,
                List.of(calculateInterestHandler), handlersByType
        );
    }

    @Test
    void poll_successfulMessage_publishesCompletedResultAndDeletesMessage() throws Exception {
        JsonNode resultNode = jsonMapper.createObjectNode().put("interest", "50.0");
        when(calculateInterestHandler.handle(any(JsonNode.class))).thenReturn(resultNode);

        Message message = buildMessage("task-1", "CALCULATE_INTEREST",
                "{\"principal\":1000,\"annualRate\":0.05,\"days\":365}");
        mockReceive(message);
        mockDelete();

        worker.poll();

        ArgumentCaptor<TaskResultMessage> captor = ArgumentCaptor.forClass(TaskResultMessage.class);
        verify(resultQueueProducer).publish(captor.capture());
        assertThat(captor.getValue().getTaskId()).isEqualTo("task-1");
        assertThat(captor.getValue().getStatus()).isEqualTo(TaskStatus.COMPLETED);
        assertThat(captor.getValue().getResult()).isEqualTo(resultNode);
        verify(sqsClient).deleteMessage(any(DeleteMessageRequest.class));
    }

    @Test
    void poll_handlerThrowsException_publishesFailedResultAndDeletesMessage() throws Exception {
        when(calculateInterestHandler.handle(any(JsonNode.class)))
                .thenThrow(new RuntimeException("Calculation failed"));

        Message message = buildMessage("task-2", "CALCULATE_INTEREST",
                "{\"principal\":1000,\"annualRate\":0.05,\"days\":365}");
        mockReceive(message);
        mockDelete();

        worker.poll();

        ArgumentCaptor<TaskResultMessage> captor = ArgumentCaptor.forClass(TaskResultMessage.class);
        verify(resultQueueProducer).publish(captor.capture());
        assertThat(captor.getValue().getTaskId()).isEqualTo("task-2");
        assertThat(captor.getValue().getStatus()).isEqualTo(TaskStatus.FAILED);
        assertThat(captor.getValue().getErrorMessage()).isEqualTo("Calculation failed");
        verify(sqsClient).deleteMessage(any(DeleteMessageRequest.class));
    }

    @Test
    void poll_noHandlerForType_publishesFailedResult() throws Exception {
        // CONVERT_CURRENCY has no handler registered
        Message message = buildMessage("task-3", "CONVERT_CURRENCY",
                "{\"amount\":100,\"fromCurrency\":\"EUR\",\"toCurrency\":\"USD\"}");
        mockReceive(message);
        mockDelete();

        worker.poll();

        ArgumentCaptor<TaskResultMessage> captor = ArgumentCaptor.forClass(TaskResultMessage.class);
        verify(resultQueueProducer).publish(captor.capture());
        assertThat(captor.getValue().getStatus()).isEqualTo(TaskStatus.FAILED);
        assertThat(captor.getValue().getTaskId()).isEqualTo("task-3");
    }

    @Test
    void poll_emptyQueue_neverPublishesOrDeletes() {
        when(sqsClient.receiveMessage(any(ReceiveMessageRequest.class)))
                .thenReturn(ReceiveMessageResponse.builder().messages(List.of()).build());

        worker.poll();

        verifyNoInteractions(resultQueueProducer);
        verify(sqsClient, never()).deleteMessage(any(DeleteMessageRequest.class));
    }

    private Message buildMessage(String taskId, String type, String payloadJson) {
        String body = String.format(
                "{\"taskId\":\"%s\",\"type\":\"%s\",\"payload\":%s}",
                taskId, type, payloadJson);
        return Message.builder()
                .messageId("msg-" + taskId)
                .body(body)
                .receiptHandle("receipt-" + taskId)
                .build();
    }

    private void mockReceive(Message... messages) {
        when(sqsClient.receiveMessage(any(ReceiveMessageRequest.class)))
                .thenReturn(ReceiveMessageResponse.builder().messages(messages).build());
    }

    private void mockDelete() {
        when(sqsClient.deleteMessage(any(DeleteMessageRequest.class)))
                .thenReturn(DeleteMessageResponse.builder().build());
    }
}
