package com.reviewbot.common.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "reviewbot")
public class ReviewBotProperties {
    private String webhookSecret = "dev-webhook-secret";
    private final Redis redis = new Redis();
    private final Outbox outbox = new Outbox();
    private final Llm llm = new Llm();
    private final Github github = new Github();
    private final Agent agent = new Agent();
    private final Budget budget = new Budget();
    private final Deadline deadline = new Deadline();

    public String getWebhookSecret() {
        return webhookSecret;
    }

    public void setWebhookSecret(String webhookSecret) {
        this.webhookSecret = webhookSecret;
    }

    public Redis getRedis() {
        return redis;
    }

    public Outbox getOutbox() {
        return outbox;
    }

    public Llm getLlm() {
        return llm;
    }

    public Github getGithub() {
        return github;
    }

    public Agent getAgent() {
        return agent;
    }

    public Budget getBudget() {
        return budget;
    }

    public Deadline getDeadline() {
        return deadline;
    }

    public static class Redis {
        private boolean enabled = true;

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }
    }

    public static class Outbox {
        private long delayMs = 500;

        public long getDelayMs() {
            return delayMs;
        }

        public void setDelayMs(long delayMs) {
            this.delayMs = delayMs;
        }
    }

    public static class Llm {
        private String provider = "heuristic";
        private String ollamaBaseUrl = "http://localhost:11434";
        private String model = "llama3.2";
        private String verifierModel = "qwen2.5:3b";
        private String fallbackModel = "heuristic";
        private int timeoutSeconds = 60;
        private String apiBaseUrl = "";
        private String apiKey = "";
        private String apiModel = "";
        private int apiMaxOutputTokens = 1024;

        public String getApiBaseUrl() { return apiBaseUrl; }
        public void setApiBaseUrl(String apiBaseUrl) { this.apiBaseUrl = apiBaseUrl; }
        public String getApiKey() { return apiKey; }
        public void setApiKey(String apiKey) { this.apiKey = apiKey; }
        public String getApiModel() { return apiModel; }
        public void setApiModel(String apiModel) { this.apiModel = apiModel; }
        public int getApiMaxOutputTokens() { return apiMaxOutputTokens; }
        public void setApiMaxOutputTokens(int apiMaxOutputTokens) { this.apiMaxOutputTokens = apiMaxOutputTokens; }

        public String getVerifierModel() {
            return verifierModel;
        }

        public void setVerifierModel(String verifierModel) {
            this.verifierModel = verifierModel;
        }

        public int getTimeoutSeconds() {
            return timeoutSeconds;
        }

        public void setTimeoutSeconds(int timeoutSeconds) {
            this.timeoutSeconds = timeoutSeconds;
        }

        public String getProvider() {
            return provider;
        }

        public void setProvider(String provider) {
            this.provider = provider;
        }

        public String getOllamaBaseUrl() {
            return ollamaBaseUrl;
        }

        public void setOllamaBaseUrl(String ollamaBaseUrl) {
            this.ollamaBaseUrl = ollamaBaseUrl;
        }

        public String getModel() {
            return model;
        }

        public void setModel(String model) {
            this.model = model;
        }

        public String getFallbackModel() {
            return fallbackModel;
        }

        public void setFallbackModel(String fallbackModel) {
            this.fallbackModel = fallbackModel;
        }
    }

    public static class Github {
        private String mode = "fixture";
        private String appId = "";
        private String privateKeyPath = "";
        private long installationId;
        private String apiBaseUrl = "https://api.github.com";
        private String fixtureRoot = "demo/fixtures";

        public String getMode() {
            return mode;
        }

        public void setMode(String mode) {
            this.mode = mode;
        }

        public String getAppId() {
            return appId;
        }

        public void setAppId(String appId) {
            this.appId = appId;
        }

        public String getPrivateKeyPath() {
            return privateKeyPath;
        }

        public void setPrivateKeyPath(String privateKeyPath) {
            this.privateKeyPath = privateKeyPath;
        }

        public long getInstallationId() {
            return installationId;
        }

        public void setInstallationId(long installationId) {
            this.installationId = installationId;
        }

        public String getApiBaseUrl() {
            return apiBaseUrl;
        }

        public void setApiBaseUrl(String apiBaseUrl) {
            this.apiBaseUrl = apiBaseUrl;
        }

        public String getFixtureRoot() {
            return fixtureRoot;
        }

        public void setFixtureRoot(String fixtureRoot) {
            this.fixtureRoot = fixtureRoot;
        }
    }

    public static class Agent {
        private String type = "security";
        private int leaseSeconds = 60;
        private int renewSeconds = 20;

        public String getType() {
            return type;
        }

        public void setType(String type) {
            this.type = type;
        }

        public int getLeaseSeconds() {
            return leaseSeconds;
        }

        public void setLeaseSeconds(int leaseSeconds) {
            this.leaseSeconds = leaseSeconds;
        }

        public int getRenewSeconds() {
            return renewSeconds;
        }

        public void setRenewSeconds(int renewSeconds) {
            this.renewSeconds = renewSeconds;
        }
    }

    public static class Budget {
        private int maxSteps = 8;
        private int maxTokens = 8000;

        public int getMaxSteps() {
            return maxSteps;
        }

        public void setMaxSteps(int maxSteps) {
            this.maxSteps = maxSteps;
        }

        public int getMaxTokens() {
            return maxTokens;
        }

        public void setMaxTokens(int maxTokens) {
            this.maxTokens = maxTokens;
        }
    }

    public static class Deadline {
        private int seconds = 360;

        public int getSeconds() {
            return seconds;
        }

        public void setSeconds(int seconds) {
            this.seconds = seconds;
        }
    }
}
