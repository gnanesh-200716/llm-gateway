package com.gateway.llmgatewayapi.controller;

import com.gateway.llmgatewayapi.dto.ChatRequest;
import com.gateway.llmgatewayapi.dto.ChatResponse;
import com.gateway.llmgatewayapi.dto.LlmResult;
import com.gateway.llmgatewayapi.model.RequestLog;
import com.gateway.llmgatewayapi.model.Tenant;
import com.gateway.llmgatewayapi.repository.RequestLogRepository;
import com.gateway.llmgatewayapi.repository.TenantRepository;
import com.gateway.llmgatewayapi.service.ApiKeyService;
import com.gateway.llmgatewayapi.service.CostCalculatorService;
import com.gateway.llmgatewayapi.service.EmbeddingService;
import com.gateway.llmgatewayapi.service.LlmRouterService;
import com.gateway.llmgatewayapi.service.RateLimiterService;
import com.gateway.llmgatewayapi.service.SemanticCacheService;
import com.gateway.llmgatewayapi.service.SemanticCacheService.CacheHit;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@RestController
@RequestMapping("/v1")
public class ChatGatewayController {

    private final TenantRepository tenantRepository;
    private final RequestLogRepository requestLogRepository;
    private final ApiKeyService apiKeyService;
    private final LlmRouterService llmRouterService;
    private final RateLimiterService rateLimiterService;
    private final CostCalculatorService costCalculatorService;
    private final EmbeddingService embeddingService;
    private final SemanticCacheService semanticCacheService;

    public ChatGatewayController(
            TenantRepository tenantRepository,
            RequestLogRepository requestLogRepository,
            ApiKeyService apiKeyService,
            LlmRouterService llmRouterService,
            RateLimiterService rateLimiterService,
            CostCalculatorService costCalculatorService,
            EmbeddingService embeddingService,
            SemanticCacheService semanticCacheService) {
        this.tenantRepository = tenantRepository;
        this.requestLogRepository = requestLogRepository;
        this.apiKeyService = apiKeyService;
        this.llmRouterService = llmRouterService;
        this.rateLimiterService = rateLimiterService;
        this.costCalculatorService = costCalculatorService;
        this.embeddingService = embeddingService;
        this.semanticCacheService = semanticCacheService;
    }

    @PostMapping("/chat")
    public ResponseEntity<?> chat(
            @RequestHeader(value = "X-API-Key", required = false) String apiKey,
            @Valid @RequestBody ChatRequest request) {

        long startTime = System.currentTimeMillis();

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

        // Gate 1: Monthly dollar budget check (402 Payment Required)
        if (tenant.getCurrentSpendUsd().compareTo(tenant.getMonthlyBudgetUsd()) >= 0) {
            long latencyMs = System.currentTimeMillis() - startTime;
            saveLog(tenant.getId(), "BLOCKED_BUDGET", "none", (int) latencyMs, 0, BigDecimal.ZERO);
            return ResponseEntity.status(HttpStatus.PAYMENT_REQUIRED)
                .body(Map.of(
                    "error", "Monthly budget exceeded",
                    "monthlyBudgetUsd", tenant.getMonthlyBudgetUsd(),
                    "currentSpendUsd", tenant.getCurrentSpendUsd()
                ));
        }

        // Gate 2: Redis sliding-window RPM check (429 Too Many Requests)
        if (!rateLimiterService.allowRequest(tenant.getId(), tenant.getRpmLimit())) {
            long latencyMs = System.currentTimeMillis() - startTime;
            saveLog(tenant.getId(), "BLOCKED_RATE_LIMIT", "none", (int) latencyMs, 0, BigDecimal.ZERO);
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                .body(Map.of(
                    "error", "Rate limit exceeded",
                    "rpmLimit", tenant.getRpmLimit()
                ));
        }

        // Gate 3: Semantic cache lookup (pgvector HNSW cosine similarity)
        Optional<String> embeddingOpt = embeddingService.embedAsPgVector(request.prompt());

        if (embeddingOpt.isPresent()) {
            Optional<CacheHit> hitOpt = semanticCacheService.findSimilar(tenant.getId(), embeddingOpt.get());
            if (hitOpt.isPresent()) {
                CacheHit hit = hitOpt.get();
                long latencyMs = System.currentTimeMillis() - startTime;
                BigDecimal zeroCost = BigDecimal.ZERO.setScale(6, RoundingMode.HALF_UP);
                double roundedSimilarity = BigDecimal.valueOf(hit.similarity())
                    .setScale(4, RoundingMode.HALF_UP)
                    .doubleValue();

                saveLog(tenant.getId(), "HIT", "cache", (int) latencyMs, 0, zeroCost);

                return ResponseEntity.ok(new ChatResponse(
                    hit.responseText(),
                    "HIT",
                    "cache",
                    hit.modelUsed(),
                    0,
                    zeroCost,
                    latencyMs,
                    roundedSimilarity
                ));
            }
        }

        // Gate 4: Live LLM call with failover, atomic billing & cache population
        LlmResult result = llmRouterService.generateWithFailover(request.prompt());
        long latencyMs = System.currentTimeMillis() - startTime;
        String status = result.failoverTriggered() ? "FAILOVER" : "MISS";

        BigDecimal costUsd = costCalculatorService.calculateCostUsd(
            result.modelUsed(),
            result.tokensUsed()
        );

        if (costUsd.compareTo(BigDecimal.ZERO) > 0) {
            tenantRepository.incrementSpend(tenant.getId(), costUsd);
        }

        if (embeddingOpt.isPresent() && result.responseText() != null && !result.responseText().isBlank()) {
            semanticCacheService.store(
                tenant.getId(),
                request.prompt(),
                result.responseText(),
                embeddingOpt.get(),
                result.modelUsed()
            );
        }

        saveLog(tenant.getId(), status, result.providerUsed(), (int) latencyMs, result.tokensUsed(), costUsd);

        return ResponseEntity.ok(new ChatResponse(
            result.responseText(),
            status,
            result.providerUsed(),
            result.modelUsed(),
            result.tokensUsed(),
            costUsd,
            latencyMs,
            null
        ));
    }

    private void saveLog(
            UUID tenantId,
            String cacheStatus,
            String providerUsed,
            int latencyMs,
            int tokensUsed,
            BigDecimal costUsd) {
        RequestLog logEntry = new RequestLog();
        logEntry.setTenantId(tenantId);
        logEntry.setCacheStatus(cacheStatus);
        logEntry.setProviderUsed(providerUsed);
        logEntry.setLatencyMs(latencyMs);
        logEntry.setTokensUsed(tokensUsed);
        logEntry.setCostUsd(costUsd);
        requestLogRepository.save(logEntry);
    }
}