package com.scalable.task_manager_service.controller;

import com.scalable.task_manager_service.dto.CreateTaskRequest;
import com.scalable.task_manager_service.dto.CreateTaskResponse;
import com.scalable.task_manager_service.dto.TaskResponse;
import com.scalable.task_manager_service.service.TaskService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

/**
 * REST endpoints for asynchronous task submission and status checks.
 */
@RestController
@RequestMapping("/tasks")
@RequiredArgsConstructor
public class TaskController {

    private final TaskService taskService;

    /**
     * Accepts a task and returns an identifier for async tracking.
     */
    @PostMapping
    @ResponseStatus(HttpStatus.ACCEPTED)
    public CreateTaskResponse createTask(@Validated @RequestBody CreateTaskRequest request) {
        return taskService.createTask(request);
    }

    /**
     * Returns the current state for a submitted task.
     */
    @GetMapping("/{taskId}")
    public TaskResponse getTask(@PathVariable("taskId") String taskId) {
        return taskService.getTask(taskId);
    }
}
