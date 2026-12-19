package com.gateway.llmgatewayapi.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ApiKeyServiceTest {

    private final ApiKeyService apiKeyService = new ApiKeyService();

    @Test
    void generateRawKeyReturnsPrefixedUniqueToken() {
        String first = apiKeyService.generateRawKey();
        String second = apiKeyService.generateRawKey();

        assertTrue(first.startsWith("gw_live_"));
        assertEquals(40, first.length()); // 8-char prefix + 32-char Base64URL (24 random bytes)
        assertNotEquals(first, second);
    }

    @Test
    void hashKeyReturnsDeterministicSha256Hex() {
        String rawKey = apiKeyService.generateRawKey();
        String hash1 = apiKeyService.hashKey(rawKey);
        String hash2 = apiKeyService.hashKey(rawKey);

        assertEquals(hash1, hash2);
        assertEquals(64, hash1.length());
        assertTrue(hash1.matches("[0-9a-f]{64}"));
        assertNotEquals(rawKey, hash1);
    }

    @Test
    void hashKeyMatchesKnownSha256Vector() {
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            apiKeyService.hashKey("abc")
        );
    }

    @Test
    void hashKeyDiffersForDifferentInputs() {
        assertNotEquals(
            apiKeyService.hashKey("gw_live_alpha"),
            apiKeyService.hashKey("gw_live_beta")
        );
    }
}
