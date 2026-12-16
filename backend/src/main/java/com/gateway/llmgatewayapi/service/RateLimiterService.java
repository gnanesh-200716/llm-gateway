package com.gateway.llmgatewayapi.service;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

import java.util.Collections;
import java.util.UUID;

@Service
public class RateLimiterService {

    private static final long WINDOW_SIZE_MS = 60_000L;

    private static final String SLIDING_WINDOW_LUA = """
        redis.call('ZREMRANGEBYSCORE', KEYS[1], 0, ARGV[1])
        local count = redis.call('ZCARD', KEYS[1])
        if count >= tonumber(ARGV[2]) then
            return 0
        end
        redis.call('ZADD', KEYS[1], ARGV[3], ARGV[4])
        redis.call('PEXPIRE', KEYS[1], 65000)
        return 1
        """;

    private final StringRedisTemplate redisTemplate;
    private final DefaultRedisScript<Long> rateLimitScript;

    public RateLimiterService(StringRedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
        this.rateLimitScript = new DefaultRedisScript<>();
        this.rateLimitScript.setScriptText(SLIDING_WINDOW_LUA);
        this.rateLimitScript.setResultType(Long.class);
    }

    public boolean allowRequest(UUID tenantId, int rpmLimit) {
        long now = System.currentTimeMillis();
        long windowStart = now - WINDOW_SIZE_MS;
        String key = "rate_limit:" + tenantId;
        String uniqueRequestId = UUID.randomUUID().toString();

        Long allowed = redisTemplate.execute(
            rateLimitScript,
            Collections.singletonList(key),
            String.valueOf(windowStart),
            String.valueOf(rpmLimit),
            String.valueOf(now),
            uniqueRequestId
        );

        return allowed != null && allowed == 1L;
    }
}