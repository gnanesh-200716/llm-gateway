package com.gateway.llmgatewayapi.controller;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/admin/analytics")
public class AnalyticsController {

    private final JdbcClient jdbcClient;

    public AnalyticsController(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    public record AnalyticsSummary(
        long totalRequests,
        long cacheHits,
        long cacheMisses,
        long failovers,
        long blockedRateLimit,
        long blockedBudget,
        double cacheHitRatePct,
        BigDecimal totalSpendUsd,
        BigDecimal estimatedSavingsUsd,
        long totalTokensUsed,
        double avgHitLatencyMs,
        double avgMissLatencyMs,
        long cachedEntries
    ) {}

    public record RequestLogView(
        UUID id,
        UUID tenantId,
        String tenantName,
        String cacheStatus,
        String providerUsed,
        int latencyMs,
        int tokensUsed,
        BigDecimal costUsd,
        String createdAt
    ) {}

    public record TenantOverview(
        UUID id,
        String name,
        int rpmLimit,
        BigDecimal monthlyBudgetUsd,
        BigDecimal currentSpendUsd,
        long totalRequests,
        long cacheHits,
        long failovers,
        String createdAt
    ) {}

    @GetMapping("/summary")
    public AnalyticsSummary getSummary() {
        String sql = """
            SELECT
                COUNT(*) AS total_requests,
                COUNT(*) FILTER (WHERE cache_status = 'HIT') AS cache_hits,
                COUNT(*) FILTER (WHERE cache_status = 'MISS') AS cache_misses,
                COUNT(*) FILTER (WHERE cache_status = 'FAILOVER') AS failovers,
                COUNT(*) FILTER (WHERE cache_status = 'BLOCKED_RATE_LIMIT') AS blocked_rate_limit,
                COUNT(*) FILTER (WHERE cache_status = 'BLOCKED_BUDGET') AS blocked_budget,
                COALESCE(SUM(cost_usd), 0) AS total_spend_usd,
                COALESCE(AVG(cost_usd) FILTER (WHERE cache_status IN ('MISS', 'FAILOVER')), 0) AS avg_miss_cost_usd,
                COALESCE(SUM(tokens_used), 0) AS total_tokens_used,
                COALESCE(AVG(latency_ms) FILTER (WHERE cache_status = 'HIT'), 0) AS avg_hit_latency_ms,
                COALESCE(AVG(latency_ms) FILTER (WHERE cache_status IN ('MISS', 'FAILOVER')), 0) AS avg_miss_latency_ms,
                (SELECT COUNT(*) FROM semantic_cache) AS cached_entries
            FROM request_logs
            """;

        return jdbcClient.sql(sql)
            .query((rs, rowNum) -> {
                long total = rs.getLong("total_requests");
                long hits = rs.getLong("cache_hits");
                long misses = rs.getLong("cache_misses");
                long failovers = rs.getLong("failovers");
                long eligible = hits + misses + failovers;

                double hitRatePct = eligible > 0
                    ? BigDecimal.valueOf((hits * 100.0) / eligible)
                        .setScale(1, RoundingMode.HALF_UP)
                        .doubleValue()
                    : 0.0;

                BigDecimal avgMissCost = rs.getBigDecimal("avg_miss_cost_usd");
                BigDecimal estimatedSavings = avgMissCost
                    .multiply(BigDecimal.valueOf(hits))
                    .setScale(6, RoundingMode.HALF_UP);

                return new AnalyticsSummary(
                    total,
                    hits,
                    misses,
                    failovers,
                    rs.getLong("blocked_rate_limit"),
                    rs.getLong("blocked_budget"),
                    hitRatePct,
                    rs.getBigDecimal("total_spend_usd").setScale(6, RoundingMode.HALF_UP),
                    estimatedSavings,
                    rs.getLong("total_tokens_used"),
                    roundOneDecimal(rs.getDouble("avg_hit_latency_ms")),
                    roundOneDecimal(rs.getDouble("avg_miss_latency_ms")),
                    rs.getLong("cached_entries")
                );
            })
            .single();
    }

    @GetMapping("/logs")
    public List<RequestLogView> getRecentLogs(@RequestParam(defaultValue = "25") int limit) {
        int safeLimit = Math.max(1, Math.min(limit, 100));

        String sql = """
            SELECT l.id,
                   l.tenant_id,
                   t.name AS tenant_name,
                   l.cache_status,
                   l.provider_used,
                   l.latency_ms,
                   l.tokens_used,
                   l.cost_usd,
                   l.created_at
            FROM request_logs l
            JOIN tenants t ON l.tenant_id = t.id
            ORDER BY l.created_at DESC
            LIMIT :limit
            """;

        return jdbcClient.sql(sql)
            .param("limit", safeLimit)
            .query((rs, rowNum) -> {
                Timestamp ts = rs.getTimestamp("created_at");
                return new RequestLogView(
                    rs.getObject("id", UUID.class),
                    rs.getObject("tenant_id", UUID.class),
                    rs.getString("tenant_name"),
                    rs.getString("cache_status"),
                    rs.getString("provider_used"),
                    rs.getInt("latency_ms"),
                    rs.getInt("tokens_used"),
                    rs.getBigDecimal("cost_usd").setScale(6, RoundingMode.HALF_UP),
                    ts != null ? ts.toInstant().toString() : null
                );
            })
            .list();
    }

    @GetMapping("/tenants")
    public List<TenantOverview> getTenants() {
        String sql = """
            SELECT t.id,
                   t.name,
                   t.rpm_limit,
                   t.monthly_budget_usd,
                   t.current_spend_usd,
                   t.created_at,
                   COUNT(l.id) AS total_requests,
                   COUNT(l.id) FILTER (WHERE l.cache_status = 'HIT') AS cache_hits,
                   COUNT(l.id) FILTER (WHERE l.cache_status = 'FAILOVER') AS failovers
            FROM tenants t
            LEFT JOIN request_logs l ON l.tenant_id = t.id
            GROUP BY t.id
            ORDER BY t.created_at DESC
            """;

        return jdbcClient.sql(sql)
            .query((rs, rowNum) -> {
                Timestamp ts = rs.getTimestamp("created_at");
                return new TenantOverview(
                    rs.getObject("id", UUID.class),
                    rs.getString("name"),
                    rs.getInt("rpm_limit"),
                    rs.getBigDecimal("monthly_budget_usd").setScale(6, RoundingMode.HALF_UP),
                    rs.getBigDecimal("current_spend_usd").setScale(6, RoundingMode.HALF_UP),
                    rs.getLong("total_requests"),
                    rs.getLong("cache_hits"),
                    rs.getLong("failovers"),
                    ts != null ? ts.toInstant().toString() : null
                );
            })
            .list();
    }

    private double roundOneDecimal(double value) {
        return BigDecimal.valueOf(value)
            .setScale(1, RoundingMode.HALF_UP)
            .doubleValue();
    }
}