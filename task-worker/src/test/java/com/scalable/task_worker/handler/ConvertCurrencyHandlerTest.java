package com.scalable.task_worker.handler;

import com.scalable.shared.model.TaskType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ConvertCurrencyHandlerTest {

    private final JsonMapper jsonMapper = new JsonMapper();
    private ConvertCurrencyHandler handler;

    @BeforeEach
    void setUp() {
        handler = new ConvertCurrencyHandler(jsonMapper);
    }

    @Test
    void supportedType_returnsConvertCurrency() {
        assertThat(handler.supportedType()).isEqualTo(TaskType.CONVERT_CURRENCY);
    }

    @Test
    void handle_eurToUsd_returnsConvertedAmount() throws Exception {
        // 100 EUR * 1.10 = 110.0000 USD
        JsonNode payload = jsonMapper.createObjectNode()
                .put("amount", new BigDecimal("100"))
                .put("fromCurrency", "EUR")
                .put("toCurrency", "USD");

        JsonNode result = handler.handle(payload);

        assertThat(result.get("convertedAmount").decimalValue())
                .isEqualByComparingTo(new BigDecimal("110.0000"));
        assertThat(result.get("rate").decimalValue())
                .isEqualByComparingTo(new BigDecimal("1.10"));
    }

    @Test
    void handle_usdToEur_returnsConvertedAmount() throws Exception {
        // 100 USD * 0.91 = 91.0000 EUR
        JsonNode payload = jsonMapper.createObjectNode()
                .put("amount", new BigDecimal("100"))
                .put("fromCurrency", "USD")
                .put("toCurrency", "EUR");

        JsonNode result = handler.handle(payload);

        assertThat(result.get("convertedAmount").decimalValue())
                .isEqualByComparingTo(new BigDecimal("91.0000"));
    }

    @Test
    void handle_eurToGbp_returnsConvertedAmount() throws Exception {
        // 200 EUR * 0.86 = 172.0000 GBP
        JsonNode payload = jsonMapper.createObjectNode()
                .put("amount", new BigDecimal("200"))
                .put("fromCurrency", "EUR")
                .put("toCurrency", "GBP");

        JsonNode result = handler.handle(payload);

        assertThat(result.get("convertedAmount").decimalValue())
                .isEqualByComparingTo(new BigDecimal("172.0000"));
    }

    @Test
    void handle_unsupportedPair_throwsIllegalArgumentException() {
        JsonNode payload = jsonMapper.createObjectNode()
                .put("amount", new BigDecimal("100"))
                .put("fromCurrency", "USD")
                .put("toCurrency", "JPY");

        assertThatThrownBy(() -> handler.handle(payload))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Unsupported currency pair");
    }

    @Test
    void handle_resultContainsAllExpectedFields() throws Exception {
        JsonNode payload = jsonMapper.createObjectNode()
                .put("amount", new BigDecimal("50"))
                .put("fromCurrency", "GBP")
                .put("toCurrency", "EUR");

        JsonNode result = handler.handle(payload);

        assertThat(result.has("originalAmount")).isTrue();
        assertThat(result.has("fromCurrency")).isTrue();
        assertThat(result.has("toCurrency")).isTrue();
        assertThat(result.has("rate")).isTrue();
        assertThat(result.has("convertedAmount")).isTrue();
    }

    @Test
    void handle_caseInsensitiveCurrencyPair() throws Exception {
        JsonNode payload = jsonMapper.createObjectNode()
                .put("amount", new BigDecimal("100"))
                .put("fromCurrency", "eur")
                .put("toCurrency", "usd");

        JsonNode result = handler.handle(payload);

        assertThat(result.get("convertedAmount").decimalValue())
                .isEqualByComparingTo(new BigDecimal("110.0000"));
    }
}
