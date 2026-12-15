package com.gateway.llmgatewayapi.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import java.math.BigDecimal;

public record CreateTenantRequest(
    @NotBlank(message = "Tenant name is required")
    String name,

    @Min(value = 1, message = "RPM limit must be at least 1")
    Integer rpmLimit,

    @DecimalMin(value = "0.01", message = "Monthly budget must be at least $0.01")
    BigDecimal monthlyBudgetUsd
) {}