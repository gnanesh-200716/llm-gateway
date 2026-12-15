package com.gateway.llmgatewayapi.service;

import com.gateway.llmgatewayapi.dto.LlmResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.util.List;
import java.util.Map;

@Service
public class LlmRouterService {

    private static final Logger log = LoggerFactory.getLogger(LlmRouterService.class);

    private final RestClient restClient;
    private final String geminiApiKey;
    private final String geminiModel;
    private final String groqApiKey;
    private final String groqModel;

    public LlmRouterService(
            @Value("${llm.gemini.api-key}") String geminiApiKey,
            @Value("${llm.gemini.model}") String geminiModel,
            @Value("${llm.groq.api-key}") String groqApiKey,
            @Value("${llm.groq.model}") String groqModel) {
        this.restClient = RestClient.builder()
            .defaultHeader("User-Agent", "llm-gateway/1.0")
            .build();
        this.geminiApiKey = geminiApiKey;
        this.geminiModel = geminiModel;
        this.groqApiKey = groqApiKey;
        this.groqModel = groqModel;
    }

    public LlmResult generateWithFailover(String prompt) {
        try {
            return callGemini(prompt);
        } catch (Exception primaryError) {
            log.warn("Primary provider (Gemini) failed: {}. Failing over to Groq...", primaryError.getMessage());
            try {
                return callGroq(prompt, true);
            } catch (Exception backupError) {
                log.error("Backup provider (Groq) also failed: {}", backupError.getMessage());
                throw new RuntimeException("Both providers failed. Primary: " + primaryError.getMessage()
                    + " | Backup: " + backupError.getMessage());
            }
        }
    }

    private LlmResult callGemini(String prompt) {
        if (geminiApiKey == null || geminiApiKey.isBlank()) {
            throw new IllegalStateException("GEMINI_API_KEY is missing");
        }

        String url = "https://generativelanguage.googleapis.com/v1beta/models/" + geminiModel + ":generateContent";
        Map<String, Object> body = Map.of(
            "contents", List.of(
                Map.of("parts", List.of(Map.of("text", prompt)))
            )
        );

        try {
            GeminiResponse response = restClient.post()
                .uri(url)
                .header("x-goog-api-key", geminiApiKey.trim())
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .retrieve()
                .body(GeminiResponse.class);

            if (response == null || response.candidates() == null || response.candidates().isEmpty()) {
                throw new IllegalStateException("Empty response from Gemini");
            }

            String text = response.candidates().get(0).content().parts().get(0).text();
            int tokens = response.usageMetadata() != null && response.usageMetadata().totalTokenCount() != null
                ? response.usageMetadata().totalTokenCount()
                : 0;

            return new LlmResult(text, "gemini", geminiModel, tokens, false);
        } catch (RestClientResponseException e) {
            throw new RuntimeException("Gemini HTTP " + e.getStatusCode() + ": " + e.getResponseBodyAsString());
        }
    }

    private LlmResult callGroq(String prompt, boolean isFailover) {
        if (groqApiKey == null || groqApiKey.isBlank()) {
            throw new IllegalStateException("GROQ_API_KEY is missing");
        }

        String url = "https://api.groq.com/openai/v1/chat/completions";
        Map<String, Object> body = Map.of(
            "model", groqModel,
            "messages", List.of(
                Map.of("role", "user", "content", prompt)
            )
        );

        try {
            GroqResponse response = restClient.post()
                .uri(url)
                .header("Authorization", "Bearer " + groqApiKey.trim())
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .retrieve()
                .body(GroqResponse.class);

            if (response == null || response.choices() == null || response.choices().isEmpty()) {
                throw new IllegalStateException("Empty response from Groq");
            }

            String text = response.choices().get(0).message().content();
            int tokens = response.usage() != null && response.usage().total_tokens() != null
                ? response.usage().total_tokens()
                : 0;

            return new LlmResult(text, "groq", groqModel, tokens, isFailover);
        } catch (RestClientResponseException e) {
            throw new RuntimeException("Groq HTTP " + e.getStatusCode() + ": " + e.getResponseBodyAsString());
        }
    }

    private record GeminiResponse(List<GeminiCandidate> candidates, GeminiUsage usageMetadata) {}
    private record GeminiCandidate(GeminiContent content) {}
    private record GeminiContent(List<GeminiPart> parts) {}
    private record GeminiPart(String text) {}
    private record GeminiUsage(Integer totalTokenCount) {}

    private record GroqResponse(List<GroqChoice> choices, GroqUsage usage) {}
    private record GroqChoice(GroqMessage message) {}
    private record GroqMessage(String content) {}
    private record GroqUsage(Integer total_tokens) {}
}