package com.reviewbot.agent;

import com.reviewbot.common.config.ReviewBotProperties;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class LlmConfigurationTest {
    @Test
    void verifierWorkerUsesADifferentModelFromTheSpecialists() {
        ReviewBotProperties properties = new ReviewBotProperties();
        properties.getLlm().setModel("llama3.2");
        properties.getLlm().setVerifierModel("qwen2.5:3b");

        properties.getAgent().setType("security");
        assertEquals("llama3.2", LlmConfiguration.modelFor(properties));

        properties.getAgent().setType("verifier");
        assertEquals("qwen2.5:3b", LlmConfiguration.modelFor(properties));

        properties.getLlm().setVerifierModel("");
        assertEquals("llama3.2", LlmConfiguration.modelFor(properties));
    }
}
