package com.scalable.task_manager_service.dto;

import com.scalable.shared.model.TaskStatus;
import com.scalable.shared.model.TaskType;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import tools.jackson.databind.JsonNode;

/**
 * API view of current task state.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TaskResponse {
    private String taskId;
    private TaskType type;
    private TaskStatus status;
    private JsonNode result;
    private String errorMessage;
    private String createdAt;
    private String updatedAt;
}
