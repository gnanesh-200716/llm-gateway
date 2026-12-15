package com.gateway.llmgatewayapi.controller;

import com.gateway.llmgatewayapi.dto.ChatRequest;
import com.gateway.llmgatewayapi.dto.ChatResponse;
import com.gateway.llmgatewayapi.dto.LlmResult;
import com.gateway.llmgatewayapi.model.RequestLog;
import com.gateway.llmgatewayapi.model.Tenant;
import com.gateway.llmgatewayapi.repository.RequestLogRepository;
import com.gateway.llmgatewayapi.repository.TenantRepository;
import com.gateway.llmgatewayapi.service.ApiKeyService;
import com.gateway.llmgatewayapi.service.LlmRouterService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;
import java.util.Optional;

@RestController
@RequestMapping("/v1")
public class ChatGatewayController {

    private final TenantRepository tenantRepository;
    private final RequestLogRepository requestLogRepository;
    private final ApiKeyService apiKeyService;
    private final LlmRouterService llmRouterService;

    public ChatGatewayController(
            TenantRepository tenantRepository,
            RequestLogRepository requestLogRepository,
            ApiKeyService apiKeyService,
            LlmRouterService llmRouterService) {
        this.tenantRepository = tenantRepository;
        this.requestLogRepository = requestLogRepository;
        this.apiKeyService = apiKeyService;
        this.llmRouterService = llmRouterService;
    }

    @PostMapping("/chat")
    public ResponseEntity<?> chat(
            @RequestHeader(value = "X-API-Key", required = false) String apiKey,
            @Valid @RequestBody ChatRequest request) {

        if (apiKey == null || apiKey.isBlank()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                .body(Map.of("error", "Missing X-API-Key header"));
        }

        String hashedKey = apiKeyService.hashKey(apiKey);
        Optional<Tenant> tenantOpt = tenantRepository.findByApiKeyHash(hashedKey);

        if (tenantOpt.isEmpty()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                .body(Map.of("error", "Invalid API key"));
        }

        Tenant tenant = tenantOpt.get();
        long startTime = System.currentTimeMillis();

        LlmResult result = llmRouterService.generateWithFailover(request.prompt());
        long latencyMs = System.currentTimeMillis() - startTime;
        String status = result.failoverTriggered() ? "FAILOVER" : "MISS";

        RequestLog logEntry = new RequestLog();
        logEntry.setTenantId(tenant.getId());
        logEntry.setCacheStatus(status);
        logEntry.setProviderUsed(result.providerUsed());
        logEntry.setLatencyMs((int) latencyMs);
        logEntry.setTokensUsed(result.tokensUsed());
        requestLogRepository.save(logEntry);

        ChatResponse response = new ChatResponse(
            result.responseText(),
            status,
            result.providerUsed(),
            result.modelUsed(),
            result.tokensUsed(),
            latencyMs
        );

        return ResponseEntity.ok(response);
    }
}