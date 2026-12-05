package com.reviewbot.agent;

public record LlmResult(String text, int promptTokens, int completionTokens, boolean reducedConfidence) {
    public int totalTokens() {
        return promptTokens + completionTokens;
    }

    public static LlmResult of(String text, String prompt) {
        int promptTokens = Math.max(1, prompt.length() / 4);
        int completionTokens = Math.max(1, text.length() / 4);
        return new LlmResult(text, promptTokens, completionTokens, false);
    }
}
