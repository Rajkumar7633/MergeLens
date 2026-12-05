package com.reviewbot.agent;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

class ResilientLlmClientTest {
    @Test
    void usesFallbackWhenPrimaryFails() {
        LlmClient primary = request -> {
            throw new IllegalStateException("llm down");
        };
        ResilientLlmClient client = new ResilientLlmClient(primary, new HeuristicLlmClient(java.util.List.of()));
        LlmResult result = client.complete(new LlmRequest("AGENT: planner", PromptGuard.wrap("diff --git a/README.md b/README.md")));
        assertTrue(result.reducedConfidence());
        assertTrue(result.text().contains("agents"));
    }
}
