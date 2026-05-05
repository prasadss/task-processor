package com.scalable.task_manager_service.repository;

import com.scalable.shared.model.TaskEntity;
import com.scalable.shared.model.TaskStatus;
import com.scalable.shared.model.TaskType;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Repository;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.GetItemRequest;
import software.amazon.awssdk.services.dynamodb.model.PutItemRequest;
import software.amazon.awssdk.services.dynamodb.model.UpdateItemRequest;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * DynamoDB-backed implementation of task persistence.
 */
@Repository
@RequiredArgsConstructor
public class DynamoDbTaskRepository implements TaskRepository {

    private final DynamoDbClient dynamoDbClient;
    private final JsonMapper jsonMapper;

    @Value("${app.dynamodb.tasks-table}")
    private String tasksTable;

    @Override
    public void save(TaskEntity taskEntity) {
        dynamoDbClient.putItem(PutItemRequest.builder()
                .tableName(tasksTable)
                .item(toItem(taskEntity))
                .build());
    }

    @Override
    public Optional<TaskEntity> findById(String taskId) {
        Map<String, AttributeValue> key = Map.of("taskId", AttributeValue.fromS(taskId));

        Map<String, AttributeValue> item = dynamoDbClient.getItem(GetItemRequest.builder()
                .tableName(tasksTable)
                .key(key)
                .build()).item();

        if (item == null || item.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(fromItem(item));
    }

    @Override
    public void updateResult(String taskId, TaskStatus status, JsonNode result, String errorMessage) {
        Map<String, AttributeValue> key = Map.of("taskId", AttributeValue.fromS(taskId));

        Map<String, String> names = new HashMap<>();
        names.put("#status", "status");
        names.put("#result", "result");
        names.put("#errorMessage", "errorMessage");
        names.put("#updatedAt", "updatedAt");

        Map<String, AttributeValue> values = new HashMap<>();
        values.put(":status", AttributeValue.fromS(status.name()));
        values.put(":result", nodeToAttribute(result));
        values.put(":errorMessage", AttributeValue.fromS(nullToEmpty(errorMessage)));
        values.put(":updatedAt", AttributeValue.fromS(Instant.now().toString()));

        dynamoDbClient.updateItem(UpdateItemRequest.builder()
                .tableName(tasksTable)
                .key(key)
                .updateExpression("SET #status = :status, #result = :result, #errorMessage = :errorMessage, #updatedAt = :updatedAt")
                .expressionAttributeNames(names)
                .expressionAttributeValues(values)
                .conditionExpression("attribute_exists(taskId)")
                .build());
    }

    private Map<String, AttributeValue> toItem(TaskEntity taskEntity) {
        Map<String, AttributeValue> item = new HashMap<>();
        item.put("taskId", AttributeValue.fromS(taskEntity.getTaskId()));
        item.put("type", AttributeValue.fromS(taskEntity.getType().name()));
        item.put("status", AttributeValue.fromS(taskEntity.getStatus().name()));
        item.put("payload", nodeToAttribute(taskEntity.getPayload()));
        item.put("result", nodeToAttribute(taskEntity.getResult()));
        item.put("errorMessage", AttributeValue.fromS(nullToEmpty(taskEntity.getErrorMessage())));
        item.put("createdAt", AttributeValue.fromS(taskEntity.getCreatedAt()));
        item.put("updatedAt", AttributeValue.fromS(taskEntity.getUpdatedAt()));
        return item;
    }

    private AttributeValue nodeToAttribute(JsonNode node) {
        if (node == null || node.isNull()) {
            return AttributeValue.fromNul(true);
        }
        if (node.isObject()) {
            Map<String, AttributeValue> map = new HashMap<>();
            for (Map.Entry<String, JsonNode> field : node.properties()) {
                map.put(field.getKey(), nodeToAttribute(field.getValue()));
            }
            return AttributeValue.fromM(map);
        }
        if (node.isArray()) {
            List<AttributeValue> list = new ArrayList<>();
            for (JsonNode n : node) {
                list.add(nodeToAttribute(n));
            }
            return AttributeValue.fromL(list);
        }
        if (node.isTextual()) {
            return AttributeValue.fromS(node.asText());
        }
        if (node.isNumber()) {
            return AttributeValue.fromN(node.numberValue().toString());
        }
        if (node.isBoolean()) {
            return AttributeValue.fromBool(node.asBoolean());
        }
        return AttributeValue.fromS(node.toString());
    }

    private TaskEntity fromItem(Map<String, AttributeValue> item) {
        return TaskEntity.builder()
                .taskId(read(item, "taskId"))
                .type(TaskType.valueOf(read(item, "type")))
                .status(TaskStatus.valueOf(read(item, "status")))
                .payload(readJson(item, "payload", "payload"))
                .result(readJson(item, "result", "result"))
                .errorMessage(read(item, "errorMessage"))
                .createdAt(read(item, "createdAt"))
                .updatedAt(read(item, "updatedAt"))
                .build();
    }

    private String read(Map<String, AttributeValue> item, String key) {
        AttributeValue value = item.get(key);
        return value == null ? "" : value.s();
    }

    private JsonNode readJson(Map<String, AttributeValue> item, String key, String legacyKey) {
        AttributeValue value = item.get(key);
        if (value != null) {
            return attributeToNode(value);
        }
        AttributeValue legacy = item.get(legacyKey);
        if (legacy == null || legacy.s() == null || legacy.s().isBlank()) {
            return jsonMapper.nullNode();
        }
        try {
            return jsonMapper.readTree(legacy.s());
        } catch (Exception e) {
            return jsonMapper.nullNode();
        }
    }

    private JsonNode attributeToNode(AttributeValue value) {
        if (value == null || Boolean.TRUE.equals(value.nul())) {
            return jsonMapper.nullNode();
        }
        if (value.m() != null && !value.m().isEmpty()) {
            tools.jackson.databind.node.ObjectNode node = jsonMapper.createObjectNode();
            for (Map.Entry<String, AttributeValue> entry : value.m().entrySet()) {
                node.set(entry.getKey(), attributeToNode(entry.getValue()));
            }
            return node;
        }
        if (value.l() != null && !value.l().isEmpty()) {
            tools.jackson.databind.node.ArrayNode array = jsonMapper.createArrayNode();
            for (AttributeValue v : value.l()) {
                array.add(attributeToNode(v));
            }
            return array;
        }
        if (value.s() != null) {
            return jsonMapper.getNodeFactory().textNode(value.s());
        }
        if (value.n() != null) {
            return jsonMapper.getNodeFactory().numberNode(new java.math.BigDecimal(value.n()));
        }
        if (value.bool() != null) {
            return jsonMapper.getNodeFactory().booleanNode(value.bool());
        }
        return jsonMapper.nullNode();
    }

    private String nullToEmpty(String value) {
        return value == null ? "" : value;
    }
}
