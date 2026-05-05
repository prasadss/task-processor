package com.scalable.shared.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import tools.jackson.databind.JsonNode;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TaskEntity {
    private String taskId;
    private TaskType type;
    private TaskStatus status;
    private JsonNode payload;
    private JsonNode result;
    private String errorMessage;
    private String createdAt;
    private String updatedAt;
}
