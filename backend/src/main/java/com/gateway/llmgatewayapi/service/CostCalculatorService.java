package com.gateway.llmgatewayapi.service;

import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Map;

@Service
public class CostCalculatorService {

    private static final BigDecimal ONE_MILLION = new BigDecimal("1000000");

    // Blended cost per 1M tokens in USD
    private static final Map<String, BigDecimal> MODEL_RATES_PER_MILLION = Map.of(
        "gemini-3.5-flash-lite", new BigDecimal("0.0750"),
        "openai/gpt-oss-120b", new BigDecimal("0.1500")
    );

    private static final BigDecimal DEFAULT_RATE_PER_MILLION = new BigDecimal("0.1000");

    public BigDecimal calculateCostUsd(String modelUsed, int tokensUsed) {
        if (tokensUsed <= 0) {
            return BigDecimal.ZERO.setScale(6, RoundingMode.HALF_UP);
        }

        BigDecimal ratePerMillion = MODEL_RATES_PER_MILLION.getOrDefault(
            modelUsed,
            DEFAULT_RATE_PER_MILLION
        );

        return ratePerMillion
            .multiply(BigDecimal.valueOf(tokensUsed))
            .divide(ONE_MILLION, 6, RoundingMode.HALF_UP);
    }
}