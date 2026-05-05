package com.scalable.task_worker.handler;

import com.scalable.shared.model.TaskType;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Map;

@Component
@RequiredArgsConstructor
public class ConvertCurrencyHandler implements TaskHandler {

    private final JsonMapper jsonMapper;

    private static final Map<String, BigDecimal> FX = Map.of(
            "EUR_USD", new BigDecimal("1.10"),
            "USD_EUR", new BigDecimal("0.91"),
            "EUR_GBP", new BigDecimal("0.86"),
            "GBP_EUR", new BigDecimal("1.16")
    );

    @Override
    public TaskType supportedType() {
        return TaskType.CONVERT_CURRENCY;
    }

    @Override
    public JsonNode handle(JsonNode payload) throws Exception {
        BigDecimal amount = payload.get("amount").decimalValue();
        String from = payload.get("fromCurrency").asText();
        String to = payload.get("toCurrency").asText();
        String key = (from + "_" + to).toUpperCase();

        BigDecimal rate = FX.get(key);
        if (rate == null) {
            throw new IllegalArgumentException("Unsupported currency pair: " + from + "->" + to);
        }

        BigDecimal converted = amount.multiply(rate).setScale(4, RoundingMode.HALF_UP);

        return jsonMapper.createObjectNode()
                .put("originalAmount", amount)
                .put("fromCurrency", from)
                .put("toCurrency", to)
                .put("rate", rate)
                .put("convertedAmount", converted);
    }
}
