package com.reviewbot.agent;

public final class ResilientLlmClient implements LlmClient {
    private final LlmClient primary;
    private final LlmClient fallback;
    private final io.github.resilience4j.circuitbreaker.CircuitBreaker circuitBreaker;
    private final io.github.resilience4j.ratelimiter.RateLimiter rateLimiter;

    public ResilientLlmClient(LlmClient primary, LlmClient fallback) {
        this.primary = primary;
        this.fallback = fallback;
        this.circuitBreaker = io.github.resilience4j.circuitbreaker.CircuitBreaker.of("llm",
                io.github.resilience4j.circuitbreaker.CircuitBreakerConfig.custom()
                        .failureRateThreshold(50)
                        .slidingWindowSize(4)
                        .minimumNumberOfCalls(2)
                        .waitDurationInOpenState(java.time.Duration.ofSeconds(15))
                        .build());
        this.rateLimiter = io.github.resilience4j.ratelimiter.RateLimiter.of("llm",
                io.github.resilience4j.ratelimiter.RateLimiterConfig.custom()
                        .limitForPeriod(30)
                        .limitRefreshPeriod(java.time.Duration.ofMinutes(1))
                        .timeoutDuration(java.time.Duration.ofMillis(20))
                        .build());
    }

    public io.github.resilience4j.circuitbreaker.CircuitBreaker circuitBreaker() {
        return circuitBreaker;
    }

    @Override
    public LlmResult complete(LlmRequest request) {
        try {
            LlmResult result = io.github.resilience4j.ratelimiter.RateLimiter.decorateSupplier(rateLimiter,
                    io.github.resilience4j.circuitbreaker.CircuitBreaker.decorateSupplier(circuitBreaker,
                            () -> primary.complete(request))).get();
            return result;
        } catch (RuntimeException ex) {
            LlmResult fallbackResult = fallback.complete(request);
            return new LlmResult(fallbackResult.text(), fallbackResult.promptTokens(),
                    fallbackResult.completionTokens(), true);
        }
    }

}
