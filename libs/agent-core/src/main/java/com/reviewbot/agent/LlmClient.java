package com.reviewbot.agent;

public interface LlmClient {
    LlmResult complete(LlmRequest request);

}
