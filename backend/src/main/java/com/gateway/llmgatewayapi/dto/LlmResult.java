package com.gateway.llmgatewayapi.dto;

public record LlmResult(
    String responseText,
    String providerUsed,
    String modelUsed,
    int tokensUsed,
    boolean failoverTriggered
) {}