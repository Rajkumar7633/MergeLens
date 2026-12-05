package com.reviewbot.agent;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

final class ChatCompletionsLlmClient implements LlmClient {
    private final RestClient client;
    private final String model;
    private final int maxOutputTokens;
    private final boolean groq;

    ChatCompletionsLlmClient(String baseUrl, String key, String model, int maxOutputTokens, Duration timeout, boolean groq) {
        if (baseUrl.isBlank() || key.isBlank() || model.isBlank()) {
            throw new IllegalArgumentException("The model API requires an endpoint, a model, and REVIEWBOT_LLM_API_KEY");
        }
        URI base;
        try {
            base = URI.create(baseUrl);
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("Invalid REVIEWBOT_LLM_API_BASE_URL");
        }
        boolean localHttp = "http".equalsIgnoreCase(base.getScheme())
                && List.of("localhost", "127.0.0.1", "[::1]").contains(base.getHost() == null ? "" : base.getHost());
        if (base.getHost() == null || (!"https".equalsIgnoreCase(base.getScheme()) && !localHttp)
                || base.getUserInfo() != null || base.getQuery() != null || base.getFragment() != null) {
            throw new IllegalArgumentException("The model API base URL must use HTTPS or loopback HTTP, with no credentials, query or fragment");
        }
        if (maxOutputTokens < 1 || timeout.isZero() || timeout.isNegative()) {
            throw new IllegalArgumentException("Model API timeout and output token limit must be positive");
        }
        var http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5))
                .followRedirects(HttpClient.Redirect.NEVER).build();
        var requests = new JdkClientHttpRequestFactory(http);
        requests.setReadTimeout(timeout);
        this.client = RestClient.builder().baseUrl(base.toString().replaceAll("/+$", ""))
                .requestFactory(requests).defaultHeaders(headers -> headers.setBearerAuth(key)).build();
        this.model = model;
        this.maxOutputTokens = maxOutputTokens;
        this.groq = groq;
    }

    @Override
    public LlmResult complete(LlmRequest request) {
        var messages = List.of(Map.of("role", "system", "content", request.system()),
                Map.of("role", "user", "content", request.user()));
        Map<String, Object> payload = new HashMap<>();
        payload.put("model", model);
        payload.put("messages", messages);
        payload.put(groq ? "max_completion_tokens" : "max_tokens", maxOutputTokens);
        if (groq && ("openai/gpt-oss-20b".equals(model) || "openai/gpt-oss-120b".equals(model))) {
            payload.put("reasoning_effort", "low");
            payload.put("include_reasoning", false);
            payload.put("response_format", Map.of("type", "json_object"));
        }
        JsonNode response = client.post().uri("/chat/completions").contentType(MediaType.APPLICATION_JSON)
                .body(payload)
                .retrieve()
                .onStatus(status -> !status.is2xxSuccessful(), (sent, received) -> {
                    throw new IllegalStateException("Model API returned HTTP " + received.getStatusCode().value());
                })
                .body(JsonNode.class);
        if (response == null) {
            throw new IllegalStateException("Model API returned an empty response");
        }
        JsonNode choice = response.path("choices").path(0);
        String text = choice.path("message").path("content").asText("");
        if (text.isBlank() || "length".equals(choice.path("finish_reason").asText())) {
            throw new IllegalStateException("Model API returned an empty or truncated completion");
        }
        JsonNode usage = response.path("usage");
        if (usage.path("prompt_tokens").canConvertToInt() && usage.path("completion_tokens").canConvertToInt()) {
            return new LlmResult(text, usage.path("prompt_tokens").asInt(), usage.path("completion_tokens").asInt(), false);
        }
        return LlmResult.of(text, request.system() + request.user());
    }
}
