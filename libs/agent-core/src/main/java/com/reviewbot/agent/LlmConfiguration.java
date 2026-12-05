package com.reviewbot.agent;

import com.reviewbot.common.config.ReviewBotProperties;
import com.reviewbot.common.model.AgentType;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;
import java.util.Locale;

@Configuration
public class LlmConfiguration {
    private static final String GROQ_BASE_URL = "https://api.groq.com/openai/v1";
    private static final String GROQ_DEFAULT_MODEL = "openai/gpt-oss-20b";

    @Bean
    public LlmClient llmClient(ReviewBotProperties properties, ObjectProvider<DiffAnalyzer> analyzers) {
        HeuristicLlmClient heuristic = new HeuristicLlmClient(analyzers.orderedStream().toList());
        var llm = properties.getLlm();
        var timeout = Duration.ofSeconds(llm.getTimeoutSeconds());
        return switch (llm.getProvider().toLowerCase(Locale.ROOT)) {
            case "heuristic" -> heuristic;
            case "ollama" -> new ResilientLlmClient(
                    new SpringAiLlmClient(llm.getOllamaBaseUrl(), modelFor(properties), timeout), heuristic);
            case "api" -> new ResilientLlmClient(new ChatCompletionsLlmClient(
                    llm.getApiBaseUrl(), llm.getApiKey(), llm.getApiModel(), llm.getApiMaxOutputTokens(), timeout, false), heuristic);
            case "groq" -> new ResilientLlmClient(new ChatCompletionsLlmClient(
                    GROQ_BASE_URL, llm.getApiKey(), llm.getApiModel().isBlank() ? GROQ_DEFAULT_MODEL : llm.getApiModel(),
                    llm.getApiMaxOutputTokens(), timeout, true), heuristic);
            default -> throw new IllegalArgumentException("REVIEWBOT_LLM_PROVIDER must be heuristic, ollama, api, or groq");
        };
    }

    public static String modelFor(ReviewBotProperties properties) {
        boolean verifier = AgentType.VERIFIER.wireName().equalsIgnoreCase(properties.getAgent().getType());
        String verifierModel = properties.getLlm().getVerifierModel();
        if (verifier && verifierModel != null && !verifierModel.isBlank()) {
            return verifierModel;
        }
        return properties.getLlm().getModel();
    }
}
