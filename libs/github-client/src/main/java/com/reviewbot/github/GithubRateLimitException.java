package com.reviewbot.github;

import java.time.Duration;

public class GithubRateLimitException extends GithubException {
    private final Duration retryAfter;

    public GithubRateLimitException(Duration retryAfter) {
        super(429, "GitHub rate limit exceeded");
        this.retryAfter = retryAfter == null ? Duration.ofSeconds(1) : retryAfter;
    }

    public Duration retryAfter() {
        return retryAfter;
    }
}
