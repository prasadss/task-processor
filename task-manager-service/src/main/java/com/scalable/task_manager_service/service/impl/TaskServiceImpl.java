package com.scalable.task_manager_service.service.impl;

import com.scalable.shared.message.TaskMessage;
import com.scalable.shared.model.TaskEntity;
import com.scalable.shared.model.TaskStatus;
import com.scalable.shared.model.TaskType;
import com.scalable.task_manager_service.dto.CreateTaskRequest;
import com.scalable.task_manager_service.dto.CreateTaskResponse;
import com.scalable.task_manager_service.dto.TaskResponse;
import com.scalable.task_manager_service.messaging.TaskQueueProducer;
import com.scalable.task_manager_service.repository.TaskRepository;
import com.scalable.task_manager_service.service.TaskService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.Locale;
import java.util.UUID;

/**
 * Default implementation of task lifecycle operations.
 */
@Service
@RequiredArgsConstructor
public class TaskServiceImpl implements TaskService {

    private final TaskRepository taskRepository;
    private final TaskQueueProducer taskQueueProducer;
    private final JsonMapper jsonMapper;

    @Override
    public CreateTaskResponse createTask(CreateTaskRequest request) {
        TaskType taskType = parseType(request.getType());
        String taskId = UUID.randomUUID().toString();
        String now = Instant.now().toString();

        TaskEntity entity = TaskEntity.builder()
                .taskId(taskId)
                .type(taskType)
                .status(TaskStatus.PENDING)
                .payload(request.getPayload())
                .errorMessage("")
                .createdAt(now)
                .updatedAt(now)
                .build();

        taskRepository.save(entity);

        TaskMessage taskMessage = TaskMessage.builder()
                .taskId(taskId)
                .type(taskType)
                .payload(request.getPayload())
                .build();

        taskQueueProducer.publish(taskMessage);

        return CreateTaskResponse.builder()
                .taskId(taskId)
                .status(TaskStatus.PENDING)
                .build();
    }

    @Override
    public TaskResponse getTask(String taskId) {
        TaskEntity entity = taskRepository.findById(taskId)
                .orElseThrow(() -> new IllegalArgumentException("Task not found: " + taskId));

        return TaskResponse.builder()
                .taskId(entity.getTaskId())
                .type(entity.getType())
                .status(entity.getStatus())
                .result(entity.getResult())
                .errorMessage(entity.getErrorMessage())
                .createdAt(entity.getCreatedAt())
                .updatedAt(entity.getUpdatedAt())
                .build();
    }
    private TaskType parseType(String rawType) {
        if (rawType == null || rawType.isBlank()) {
            throw new IllegalArgumentException("Task type is required");
        }

        String normalized = rawType.trim()
                .toUpperCase(Locale.ROOT)
                .replace('-', '_');

        try {
            return TaskType.valueOf(normalized);
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("Unsupported task type: " + rawType);
        }
    }
}
