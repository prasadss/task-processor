package com.scalable.task_manager_service.controller;

import com.scalable.shared.model.TaskStatus;
import com.scalable.shared.model.TaskType;
import com.scalable.task_manager_service.dto.CreateTaskResponse;
import com.scalable.task_manager_service.dto.TaskResponse;
import com.scalable.task_manager_service.exception.GlobalExceptionHandler;
import com.scalable.task_manager_service.service.TaskService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
class TaskControllerTest {

    @Mock private TaskService taskService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders
                .standaloneSetup(new TaskController(taskService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void createTask_returns202WithTaskIdAndPendingStatus() throws Exception {
        when(taskService.createTask(any())).thenReturn(
                CreateTaskResponse.builder()
                        .taskId("task-xyz")
                        .status(TaskStatus.PENDING)
                        .build()
        );

        mockMvc.perform(post("/tasks")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"type\":\"CALCULATE_INTEREST\",\"payload\":{\"principal\":1000,\"annualRate\":0.05,\"days\":365}}"))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.taskId").value("task-xyz"))
                .andExpect(jsonPath("$.status").value("PENDING"));
    }

    @Test
    void getTask_returns200WithTaskDetails() throws Exception {
        when(taskService.getTask("task-xyz")).thenReturn(
                TaskResponse.builder()
                        .taskId("task-xyz")
                        .type(TaskType.CALCULATE_INTEREST)
                        .status(TaskStatus.COMPLETED)
                        .errorMessage("")
                        .createdAt("2024-01-01T00:00:00Z")
                        .updatedAt("2024-01-01T00:01:00Z")
                        .build()
        );

        mockMvc.perform(get("/tasks/task-xyz"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.taskId").value("task-xyz"))
                .andExpect(jsonPath("$.status").value("COMPLETED"))
                .andExpect(jsonPath("$.type").value("CALCULATE_INTEREST"));
    }

    @Test
    void getTask_whenTaskNotFound_returns400() throws Exception {
        when(taskService.getTask("bad-id"))
                .thenThrow(new IllegalArgumentException("Task not found: bad-id"));

        mockMvc.perform(get("/tasks/bad-id"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Task not found: bad-id"))
                .andExpect(jsonPath("$.status").value(400));
    }

    @Test
    void createTask_whenServiceThrowsForInvalidType_returns400() throws Exception {
        when(taskService.createTask(any()))
                .thenThrow(new IllegalArgumentException("Unsupported task type: INVALID"));

        mockMvc.perform(post("/tasks")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"type\":\"INVALID\",\"payload\":{}}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Unsupported task type: INVALID"));
    }
}
