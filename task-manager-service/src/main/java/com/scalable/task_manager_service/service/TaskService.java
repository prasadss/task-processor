package com.scalable.task_manager_service.service;

import com.scalable.task_manager_service.dto.CreateTaskRequest;
import com.scalable.task_manager_service.dto.CreateTaskResponse;
import com.scalable.task_manager_service.dto.TaskResponse;

public interface TaskService {
    CreateTaskResponse createTask(CreateTaskRequest request);
    TaskResponse getTask(String taskId);
}
