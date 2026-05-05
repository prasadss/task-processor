package com.scalable.task_manager_service.dto;

import lombok.Data;
import software.amazon.awssdk.annotations.NotNull;
import tools.jackson.databind.JsonNode;

/**
 * Request body for creating an asynchronous task.
 */
@Data
public class CreateTaskRequest {
    @NotNull
    private String type;

    @NotNull
    private JsonNode payload;
}
