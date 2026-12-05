package com.reviewbot.agent;

public record Budget(int maxSteps, int maxTokens) {
    public Budget {
        if (maxSteps < 1) {
            throw new IllegalArgumentException("maxSteps must be positive");
        }
        if (maxTokens < 1) {
            throw new IllegalArgumentException("maxTokens must be positive");
        }
    }
}
