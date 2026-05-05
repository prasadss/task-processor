package com.scalable.task_worker.handler;

import com.scalable.shared.model.TaskType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CalculateInterestHandlerTest {

    private final JsonMapper jsonMapper = new JsonMapper();
    private CalculateInterestHandler handler;

    @BeforeEach
    void setUp() {
        handler = new CalculateInterestHandler(jsonMapper);
    }

    @Test
    void supportedType_returnsCalculateInterest() {
        assertThat(handler.supportedType()).isEqualTo(TaskType.CALCULATE_INTEREST);
    }

    @Test
    void handle_fullYear_returnsCorrectInterest() throws Exception {
        // 1000 * 0.05 * 365 / 365 = 50.000000
        JsonNode payload = jsonMapper.createObjectNode()
                .put("principal", new BigDecimal("1000"))
                .put("annualRate", new BigDecimal("0.05"))
                .put("days", 365);

        JsonNode result = handler.handle(payload);

        assertThat(result.get("interest").decimalValue())
                .isEqualByComparingTo(new BigDecimal("50.000000"));
    }

    @Test
    void handle_partialYear_returnsCorrectInterest() throws Exception {
        // 10000 * 0.10 * 30 / 365 = 82.191781 (HALF_UP at 6 decimal places)
        JsonNode payload = jsonMapper.createObjectNode()
                .put("principal", new BigDecimal("10000"))
                .put("annualRate", new BigDecimal("0.10"))
                .put("days", 30);

        JsonNode result = handler.handle(payload);

        assertThat(result.get("interest").decimalValue())
                .isEqualByComparingTo(new BigDecimal("82.191781"));
    }

    @Test
    void handle_zeroRate_returnsZeroInterest() throws Exception {
        JsonNode payload = jsonMapper.createObjectNode()
                .put("principal", new BigDecimal("5000"))
                .put("annualRate", new BigDecimal("0.00"))
                .put("days", 100);

        JsonNode result = handler.handle(payload);

        assertThat(result.get("interest").decimalValue())
                .isEqualByComparingTo(BigDecimal.ZERO);
    }

    @Test
    void handle_missingPrincipal_throwsException() {
        JsonNode payload = jsonMapper.createObjectNode()
                .put("annualRate", new BigDecimal("0.05"))
                .put("days", 365);

        assertThatThrownBy(() -> handler.handle(payload))
                .isInstanceOf(Exception.class);
    }

    @Test
    void handle_resultContainsInterestField() throws Exception {
        JsonNode payload = jsonMapper.createObjectNode()
                .put("principal", new BigDecimal("1000"))
                .put("annualRate", new BigDecimal("0.05"))
                .put("days", 365);

        JsonNode result = handler.handle(payload);

        assertThat(result.has("interest")).isTrue();
        assertThat(result.isObject()).isTrue();
    }
}
