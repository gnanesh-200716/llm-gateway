package com.gateway.llmgatewayapi.controller;

import com.gateway.llmgatewayapi.dto.CreateTenantRequest;
import com.gateway.llmgatewayapi.dto.CreateTenantResponse;
import com.gateway.llmgatewayapi.model.Tenant;
import com.gateway.llmgatewayapi.repository.TenantRepository;
import com.gateway.llmgatewayapi.service.ApiKeyService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;

@RestController
@RequestMapping("/admin/tenants")
public class AdminTenantController {

    private final TenantRepository tenantRepository;
    private final ApiKeyService apiKeyService;

    public AdminTenantController(TenantRepository tenantRepository, ApiKeyService apiKeyService) {
        this.tenantRepository = tenantRepository;
        this.apiKeyService = apiKeyService;
    }

    @PostMapping
    public ResponseEntity<CreateTenantResponse> createTenant(@Valid @RequestBody CreateTenantRequest request) {
        String rawApiKey = apiKeyService.generateRawKey();
        String hashedApiKey = apiKeyService.hashKey(rawApiKey);

        Tenant tenant = new Tenant();
        tenant.setName(request.name());
        tenant.setApiKeyHash(hashedApiKey);
        tenant.setRpmLimit(request.rpmLimit() != null ? request.rpmLimit() : 20);
        tenant.setMonthlyBudgetUsd(
            request.monthlyBudgetUsd() != null ? request.monthlyBudgetUsd() : new BigDecimal("5.0000")
        );

        Tenant saved = tenantRepository.save(tenant);

        CreateTenantResponse response = new CreateTenantResponse(
            saved.getId(),
            saved.getName(),
            rawApiKey,
            saved.getRpmLimit(),
            saved.getMonthlyBudgetUsd(),
            "Save this API key now. For security, it will never be shown again."
        );

        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }
}