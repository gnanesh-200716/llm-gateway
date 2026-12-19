package com.gateway.llmgatewayapi.service;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;

class CostCalculatorServiceTest {

    private final CostCalculatorService costCalculator = new CostCalculatorService();

    @Test
    void returnsZeroScaledToSixDecimalsForNonPositiveTokens() {
        BigDecimal expected = new BigDecimal("0.000000");

        assertEquals(expected, costCalculator.calculateCostUsd("gemini-3.5-flash-lite", 0));
        assertEquals(expected, costCalculator.calculateCostUsd("openai/gpt-oss-120b", -10));
    }

    @Test
    void calculatesGeminiFlashLiteCostWithHalfUpRounding() {
        // 0.0750 * 37 / 1,000,000 = 0.000002775 -> 0.000003
        assertEquals(
            new BigDecimal("0.000003"),
            costCalculator.calculateCostUsd("gemini-3.5-flash-lite", 37)
        );
        // 0.0750 * 17 / 1,000,000 = 0.000001275 -> 0.000001
        assertEquals(
            new BigDecimal("0.000001"),
            costCalculator.calculateCostUsd("gemini-3.5-flash-lite", 17)
        );
    }

    @Test
    void calculatesGroqBackupModelCost() {
        // 0.1500 * 161 / 1,000,000 = 0.00002415 -> 0.000024
        assertEquals(
            new BigDecimal("0.000024"),
            costCalculator.calculateCostUsd("openai/gpt-oss-120b", 161)
        );
        assertEquals(
            new BigDecimal("0.150000"),
            costCalculator.calculateCostUsd("openai/gpt-oss-120b", 1_000_000)
        );
    }

    @Test
    void usesDefaultRateForUnknownModel() {
        assertEquals(
            new BigDecimal("0.100000"),
            costCalculator.calculateCostUsd("unknown-model", 1_000_000)
        );
    }

    @Test
    void roundsExactHalfUpAtSixthDecimalPlace() {
        // 0.1000 * 5 / 1,000,000 = 0.0000005 -> 0.000001
        assertEquals(
            new BigDecimal("0.000001"),
            costCalculator.calculateCostUsd("unknown-model", 5)
        );
    }
}
