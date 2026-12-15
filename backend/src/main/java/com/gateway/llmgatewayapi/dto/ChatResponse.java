package com.gateway.llmgatewayapi.dto;

public record ChatResponse(
    String answer,
    String cacheStatus,
    String providerUsed,
    String modelUsed,
    int tokensUsed,
    long latencyMs
) {}