package com.gateway.llmgatewayapi.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import java.util.Optional;
import java.util.UUID;

@Service
public class SemanticCacheService {

    private static final Logger log = LoggerFactory.getLogger(SemanticCacheService.class);

    private final JdbcClient jdbcClient;
    private final double similarityThreshold;

    public SemanticCacheService(
            JdbcClient jdbcClient,
            @Value("${llm.cache.similarity-threshold:0.88}") double similarityThreshold) {
        this.jdbcClient = jdbcClient;
        this.similarityThreshold = similarityThreshold;
    }

    public record CacheHit(String responseText, String modelUsed, double similarity) {}

    public Optional<CacheHit> findSimilar(UUID tenantId, String pgVectorLiteral) {
        String sql = """
            SELECT response_text,
                   model_used,
                   (1 - (embedding <=> CAST(:embedding AS vector))) AS similarity
            FROM semantic_cache
            WHERE tenant_id = :tenantId
              AND (1 - (embedding <=> CAST(:embedding AS vector))) >= :threshold
            ORDER BY embedding <=> CAST(:embedding AS vector) ASC
            LIMIT 1
            """;

        try {
            return jdbcClient.sql(sql)
                .param("tenantId", tenantId)
                .param("embedding", pgVectorLiteral)
                .param("threshold", similarityThreshold)
                .query((rs, rowNum) -> new CacheHit(
                    rs.getString("response_text"),
                    rs.getString("model_used"),
                    rs.getDouble("similarity")
                ))
                .optional();
        } catch (Exception e) {
            log.warn("Semantic cache lookup failed (failing open): {}", e.getMessage());
            return Optional.empty();
        }
    }

    public void store(
            UUID tenantId,
            String promptText,
            String responseText,
            String pgVectorLiteral,
            String modelUsed) {
        String sql = """
            INSERT INTO semantic_cache (tenant_id, prompt_text, response_text, embedding, model_used)
            VALUES (:tenantId, :promptText, :responseText, CAST(:embedding AS vector), :modelUsed)
            """;

        try {
            jdbcClient.sql(sql)
                .param("tenantId", tenantId)
                .param("promptText", promptText)
                .param("responseText", responseText)
                .param("embedding", pgVectorLiteral)
                .param("modelUsed", modelUsed)
                .update();
        } catch (Exception e) {
            log.warn("Failed to store entry in semantic cache: {}", e.getMessage());
        }
    }
}