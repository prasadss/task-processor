package com.scalable.task_worker.handler;

import com.scalable.shared.model.TaskType;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Computes simple interest from principal/rate/days.
 */
@Component
@RequiredArgsConstructor
public class CalculateInterestHandler implements TaskHandler {

    private final JsonMapper jsonMapper;

    @Override
    public TaskType supportedType() {
        return TaskType.CALCULATE_INTEREST;
    }

    @Override
    public JsonNode handle(JsonNode payload) throws Exception {
        BigDecimal principal = payload.get("principal").decimalValue();
        BigDecimal annualRate = payload.get("annualRate").decimalValue();
        int days = payload.get("days").asInt();

        BigDecimal interest = principal
                .multiply(annualRate)
                .multiply(BigDecimal.valueOf(days))
                .divide(BigDecimal.valueOf(365), 6, RoundingMode.HALF_UP);

        return jsonMapper.createObjectNode()
                .put("interest", interest);
    }
}
