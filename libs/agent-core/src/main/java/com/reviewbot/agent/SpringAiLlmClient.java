package com.reviewbot.agent;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.ollama.OllamaChatModel;
import org.springframework.ai.ollama.api.OllamaApi;
import org.springframework.ai.ollama.api.OllamaChatOptions;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.retry.support.RetryTemplate;
import org.springframework.web.client.RestClient;

import java.time.Duration;

public final class SpringAiLlmClient implements LlmClient {
    private final ChatClient chatClient;
    private final String model;

    public SpringAiLlmClient(String baseUrl, String model, Duration timeout) {
        SimpleClientHttpRequestFactory requests = new SimpleClientHttpRequestFactory();
        requests.setConnectTimeout(Duration.ofSeconds(5));
        requests.setReadTimeout(timeout);
        OllamaApi api = OllamaApi.builder()
                .baseUrl(baseUrl)
                .restClientBuilder(RestClient.builder().requestFactory(requests))
                .build();
        OllamaChatModel chatModel = OllamaChatModel.builder()
                .ollamaApi(api)
                .retryTemplate(RetryTemplate.builder().maxAttempts(1).build())
                .defaultOptions(OllamaChatOptions.builder().model(model).temperature(0.1).format("json").build())
                .build();
        this.chatClient = ChatClient.create(chatModel);
        this.model = model;
    }

    public String model() {
        return model;
    }

    @Override
    public LlmResult complete(LlmRequest request) {
        ChatResponse response = chatClient.prompt()
                .system(request.system())
                .user(request.user())
                .call()
                .chatResponse();
        String text = response == null || response.getResult() == null ? null : response.getResult().getOutput().getText();
        if (text == null || text.isBlank()) {
            throw new IllegalStateException("Ollama model " + model + " returned an empty response");
        }
        Usage usage = response.getMetadata() == null ? null : response.getMetadata().getUsage();
        if (usage != null && usage.getPromptTokens() != null && usage.getPromptTokens() > 0) {
            int completion = usage.getCompletionTokens() == null ? 0 : usage.getCompletionTokens();
            return new LlmResult(text, usage.getPromptTokens(), completion, false);
        }
        return LlmResult.of(text, request.system() + request.user());
    }
}
