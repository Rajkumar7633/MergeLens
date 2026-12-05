package com.reviewbot.agent;

import com.reviewbot.common.json.Jsons;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ChatCompletionsLlmClientTest {
    @Test
    void sendsBearerKeyAndTokenLimitAndFallsBackOnQuotaErrors() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var authorization = new AtomicReference<String>();
        var body = new AtomicReference<String>();
        server.createContext("/v1/chat/completions", exchange -> {
            authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
            body.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            boolean rateLimited = body.get().contains("quota");
            byte[] response = (rateLimited ? "{}" : """
                    {"choices":[{"message":{"content":"model response"},"finish_reason":"stop"}],
                     "usage":{"prompt_tokens":40,"completion_tokens":5}}
                    """).getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(rateLimited ? 429 : 200, response.length);
            try (var output = exchange.getResponseBody()) {
                output.write(response);
            }
        });
        server.start();
        try {
            String base = "http://127.0.0.1:" + server.getAddress().getPort() + "/v1";
            var provider = new ChatCompletionsLlmClient(base, "test-key", "openai/gpt-oss-20b", 512, Duration.ofSeconds(2), true);
            var client = new ResilientLlmClient(provider, new HeuristicLlmClient(List.of()));
            var result = client.complete(new LlmRequest("AGENT: design", "a diff"));
            assertEquals("model response", result.text());
            assertEquals(45, result.totalTokens());
            assertFalse(result.reducedConfidence());
            assertEquals("Bearer test-key", authorization.get());
            var sent = Jsons.mapper().readTree(body.get());
            assertEquals("openai/gpt-oss-20b", sent.path("model").asText());
            assertEquals(512, sent.path("max_completion_tokens").asInt());
            assertEquals("json_object", sent.path("response_format").path("type").asText());
            assertEquals("low", sent.path("reasoning_effort").asText());
            assertEquals(false, sent.path("include_reasoning").booleanValue());
            assertFalse(sent.has("reasoning_format"));
            assertEquals("a diff", sent.path("messages").path(1).path("content").asText());
            assertFalse(body.get().contains("test-key"));
            assertTrue(client.complete(new LlmRequest("AGENT: design", "quota")).reducedConfidence());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void rejectsMissingCredentialsAndUnencryptedRemoteEndpoints() {
        assertThrows(IllegalArgumentException.class, () -> new ChatCompletionsLlmClient(
                "https://example.com/v1", "", "test-model", 512, Duration.ofSeconds(2), false));
        assertThrows(IllegalArgumentException.class, () -> new ChatCompletionsLlmClient(
                "http://example.com/v1", "test-key", "test-model", 512, Duration.ofSeconds(2), false));
    }
}
