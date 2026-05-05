package com.scalable.task_manager_service.service;

import com.scalable.shared.message.TaskMessage;
import com.scalable.shared.model.TaskEntity;
import com.scalable.shared.model.TaskStatus;
import com.scalable.shared.model.TaskType;
import com.scalable.task_manager_service.dto.CreateTaskRequest;
import com.scalable.task_manager_service.dto.CreateTaskResponse;
import com.scalable.task_manager_service.dto.TaskResponse;
import com.scalable.task_manager_service.messaging.TaskQueueProducer;
import com.scalable.task_manager_service.repository.TaskRepository;
import com.scalable.task_manager_service.service.impl.TaskServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TaskServiceImplTest {

    @Mock private TaskRepository taskRepository;
    @Mock private TaskQueueProducer taskQueueProducer;

    private final JsonMapper jsonMapper = new JsonMapper();
    private TaskServiceImpl taskService;

    @BeforeEach
    void setUp() {
        taskService = new TaskServiceImpl(taskRepository, taskQueueProducer, jsonMapper);
    }

    @Test
    void createTask_returnsPendingResponseWithGeneratedId() {
        JsonNode payload = jsonMapper.createObjectNode().put("principal", 1000);
        CreateTaskRequest request = buildRequest("CALCULATE_INTEREST", payload);

        CreateTaskResponse response = taskService.createTask(request);

        assertThat(response.getTaskId()).isNotBlank();
        assertThat(response.getStatus()).isEqualTo(TaskStatus.PENDING);
    }

    @Test
    void createTask_savesEntityWithCorrectFields() {
        JsonNode payload = jsonMapper.createObjectNode().put("principal", 1000);
        CreateTaskRequest request = buildRequest("CALCULATE_INTEREST", payload);

        taskService.createTask(request);

        ArgumentCaptor<TaskEntity> entityCaptor = ArgumentCaptor.forClass(TaskEntity.class);
        verify(taskRepository).save(entityCaptor.capture());
        TaskEntity saved = entityCaptor.getValue();
        assertThat(saved.getStatus()).isEqualTo(TaskStatus.PENDING);
        assertThat(saved.getType()).isEqualTo(TaskType.CALCULATE_INTEREST);
        assertThat(saved.getPayload()).isEqualTo(payload);
        assertThat(saved.getTaskId()).isNotBlank();
        assertThat(saved.getCreatedAt()).isNotBlank();
    }

    @Test
    void createTask_publishesTaskMessageWithSameIdAndPayload() {
        JsonNode payload = jsonMapper.createObjectNode().put("amount", 100);
        CreateTaskRequest request = buildRequest("CONVERT_CURRENCY", payload);

        CreateTaskResponse response = taskService.createTask(request);

        ArgumentCaptor<TaskMessage> messageCaptor = ArgumentCaptor.forClass(TaskMessage.class);
        verify(taskQueueProducer).publish(messageCaptor.capture());
        TaskMessage published = messageCaptor.getValue();
        assertThat(published.getTaskId()).isEqualTo(response.getTaskId());
        assertThat(published.getType()).isEqualTo(TaskType.CONVERT_CURRENCY);
        assertThat(published.getPayload()).isEqualTo(payload);
    }

    @Test
    void createTask_acceptsHyphenatedTypeLowercase() {
        CreateTaskRequest request = buildRequest("convert-currency",
                jsonMapper.createObjectNode().put("amount", 50));

        CreateTaskResponse response = taskService.createTask(request);

        assertThat(response.getStatus()).isEqualTo(TaskStatus.PENDING);
        ArgumentCaptor<TaskEntity> captor = ArgumentCaptor.forClass(TaskEntity.class);
        verify(taskRepository).save(captor.capture());
        assertThat(captor.getValue().getType()).isEqualTo(TaskType.CONVERT_CURRENCY);
    }

    @Test
    void createTask_throwsForUnknownType() {
        CreateTaskRequest request = buildRequest("UNKNOWN_TYPE", jsonMapper.createObjectNode());

        assertThatThrownBy(() -> taskService.createTask(request))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Unsupported task type");
    }

    @Test
    void createTask_throwsForNullType() {
        CreateTaskRequest request = buildRequest(null, jsonMapper.createObjectNode());

        assertThatThrownBy(() -> taskService.createTask(request))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Task type is required");
    }

    @Test
    void createTask_throwsForBlankType() {
        CreateTaskRequest request = buildRequest("   ", jsonMapper.createObjectNode());

        assertThatThrownBy(() -> taskService.createTask(request))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Task type is required");
    }

    @Test
    void getTask_returnsTaskResponseMappedFromEntity() {
        JsonNode result = jsonMapper.createObjectNode().put("interest", "50.00");
        TaskEntity entity = TaskEntity.builder()
                .taskId("task-abc")
                .type(TaskType.CALCULATE_INTEREST)
                .status(TaskStatus.COMPLETED)
                .result(result)
                .errorMessage("")
                .createdAt("2024-01-01T00:00:00Z")
                .updatedAt("2024-01-01T00:01:00Z")
                .build();
        when(taskRepository.findById("task-abc")).thenReturn(Optional.of(entity));

        TaskResponse response = taskService.getTask("task-abc");

        assertThat(response.getTaskId()).isEqualTo("task-abc");
        assertThat(response.getType()).isEqualTo(TaskType.CALCULATE_INTEREST);
        assertThat(response.getStatus()).isEqualTo(TaskStatus.COMPLETED);
        assertThat(response.getResult()).isEqualTo(result);
        assertThat(response.getErrorMessage()).isEmpty();
    }

    @Test
    void getTask_throwsWhenTaskNotFound() {
        when(taskRepository.findById("missing-id")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> taskService.getTask("missing-id"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Task not found: missing-id");
    }

    private CreateTaskRequest buildRequest(String type, JsonNode payload) {
        CreateTaskRequest request = new CreateTaskRequest();
        request.setType(type);
        request.setPayload(payload);
        return request;
    }
}
