package com.gateway.llmgatewayapi.dto;

import java.math.BigDecimal;

public record ChatResponse(
    String answer,
    String cacheStatus,
    String providerUsed,
    String modelUsed,
    int tokensUsed,
    BigDecimal costUsd,
    long latencyMs,
    Double cacheSimilarity
) {}