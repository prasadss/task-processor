package com.scalable.shared.message;

import com.scalable.shared.model.TaskStatus;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import tools.jackson.databind.JsonNode;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TaskResultMessage {
    private String taskId;
    private TaskStatus status;
    private JsonNode result;
    private String errorMessage;
}
