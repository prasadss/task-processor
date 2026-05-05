package com.scalable.task_manager_service.dto;

import com.scalable.shared.model.TaskStatus;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
/**
 * Response returned after task submission.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class CreateTaskResponse {
    private String taskId;
    private TaskStatus status;
}
