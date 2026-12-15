package com.gateway.llmgatewayapi.dto;

import java.math.BigDecimal;
import java.util.UUID;

public record CreateTenantResponse(
    UUID id,
    String name,
    String apiKey,
    Integer rpmLimit,
    BigDecimal monthlyBudgetUsd,
    String warning
) {}