package com.reviewbot.agent;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SpringAiLlmClientTest {
    private HttpServer server;

    @AfterEach
    void stop() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void sendsTheConfiguredModelInJsonModeAndReadsReportedTokens() throws IOException {
        AtomicReference<String> request = new AtomicReference<>();
        start(200, """
                {"model":"qwen2.5:3b","created_at":"2026-10-30T08:00:00Z",
                 "message":{"role":"assistant","content":"{\\"action\\":\\"FINISH\\",\\"findings\\":[]}"},
                 "done_reason":"stop","done":true,"prompt_eval_count":42,"eval_count":7}
                """, request, new AtomicInteger());

        LlmResult result = new SpringAiLlmClient(baseUrl(), "qwen2.5:3b", Duration.ofSeconds(5))
                .complete(new LlmRequest("AGENT: verifier", "diff"));

        assertEquals("{\"action\":\"FINISH\",\"findings\":[]}", result.text());
        assertEquals(42, result.promptTokens());
        assertEquals(7, result.completionTokens());
        assertTrue(request.get().contains("\"model\":\"qwen2.5:3b\""), request.get());
        assertTrue(request.get().contains("\"format\":\"json\""), request.get());
        assertTrue(request.get().contains("AGENT: verifier"), request.get());
    }

    @Test
    void anOllamaOutageFallsBackToTheHeuristicAndMarksReducedConfidence() throws IOException {
        AtomicInteger calls = new AtomicInteger();
        start(500, "{\"error\":\"model not loaded\"}", new AtomicReference<>(), calls);
        ResilientLlmClient client = new ResilientLlmClient(
                new SpringAiLlmClient(baseUrl(), "llama3.2", Duration.ofSeconds(5)),
                new HeuristicLlmClient(List.of()));

        LlmResult result = client.complete(new LlmRequest("AGENT: design", PromptGuard.wrap("diff --git a/x b/x")));

        assertTrue(calls.get() >= 1);
        assertTrue(result.reducedConfidence());
        assertTrue(result.text().contains("FINISH"));
        assertFalse(result.text().isBlank());
    }

    private void start(int status, String body, AtomicReference<String> request, AtomicInteger calls) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/chat", exchange -> {
            calls.incrementAndGet();
            request.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
    }

    private String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }
}
