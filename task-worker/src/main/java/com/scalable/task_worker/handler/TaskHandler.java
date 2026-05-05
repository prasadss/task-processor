package com.scalable.task_worker.handler;

import com.scalable.shared.model.TaskType;
import tools.jackson.databind.JsonNode;

public interface TaskHandler {
    TaskType supportedType();
    JsonNode handle(JsonNode payload) throws Exception;
}
