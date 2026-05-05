package com.scalable.task_manager_service.repository;


import com.scalable.shared.model.TaskEntity;
import com.scalable.shared.model.TaskStatus;
import tools.jackson.databind.JsonNode;

import java.util.Optional;

/**
 * Task repository
 */
public interface TaskRepository {

    void save(TaskEntity taskEntity);
    Optional<TaskEntity> findById(String taskId);
    void updateResult(String taskId, TaskStatus status, JsonNode result, String errorMessage);
}
