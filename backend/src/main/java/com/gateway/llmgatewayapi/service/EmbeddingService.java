package com.gateway.llmgatewayapi.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

@Service
public class EmbeddingService {

    private static final Logger log = LoggerFactory.getLogger(EmbeddingService.class);
    private static final int EXPECTED_DIMENSIONS = 768;

    private final RestClient restClient;
    private final String geminiApiKey;
    private final String embeddingModel;

    public EmbeddingService(
            @Value("${llm.gemini.api-key}") String geminiApiKey,
            @Value("${llm.gemini.embedding-model}") String embeddingModel) {
        this.restClient = RestClient.builder()
            .defaultHeader("User-Agent", "llm-gateway/1.0")
            .build();
        this.geminiApiKey = geminiApiKey;
        this.embeddingModel = embeddingModel;
    }

    /**
     * Converts text into a 768-dimension embedding formatted as a pgvector literal: "[0.12,-0.04,...]".
     * Returns Optional.empty() on failure so the gateway fails open and calls the live LLM instead.
     */
    public Optional<String> embedAsPgVector(String text) {
        if (geminiApiKey == null || geminiApiKey.isBlank()) {
            log.warn("GEMINI_API_KEY missing; skipping semantic cache embedding.");
            return Optional.empty();
        }

        String url = "https://generativelanguage.googleapis.com/v1beta/models/"
            + embeddingModel + ":embedContent";

        Map<String, Object> body = Map.of(
            "content", Map.of("parts", List.of(Map.of("text", text))),
            "outputDimensionality", EXPECTED_DIMENSIONS
        );

        try {
            EmbedResponse response = restClient.post()
                .uri(url)
                .header("x-goog-api-key", geminiApiKey.trim())
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .retrieve()
                .body(EmbedResponse.class);

            if (response == null || response.embedding() == null || response.embedding().values() == null) {
                log.warn("Empty embedding response from Gemini");
                return Optional.empty();
            }

            List<Double> values = response.embedding().values();
            if (values.size() != EXPECTED_DIMENSIONS) {
                log.warn("Unexpected embedding dimensions: expected {}, got {}", EXPECTED_DIMENSIONS, values.size());
                return Optional.empty();
            }

            String vectorLiteral = values.stream()
                .map(String::valueOf)
                .collect(Collectors.joining(",", "[", "]"));

            return Optional.of(vectorLiteral);
        } catch (RestClientResponseException e) {
            log.warn("Embedding API HTTP {}: {}", e.getStatusCode(), e.getResponseBodyAsString());
            return Optional.empty();
        } catch (Exception e) {
            log.warn("Failed to generate embedding: {}", e.getMessage());
            return Optional.empty();
        }
    }

    private record EmbedResponse(EmbeddingData embedding) {}
    private record EmbeddingData(List<Double> values) {}
}