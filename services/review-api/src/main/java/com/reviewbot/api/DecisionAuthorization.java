package com.reviewbot.api;

import com.reviewbot.common.config.ReviewBotProperties;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;

@Configuration
class DecisionAuthorization {
    static final String AUTHENTICATED_REVIEWER = "com.reviewbot.api.authenticatedReviewer";

    @Bean
    FilterRegistrationBean<OncePerRequestFilter> decisionAuthorizationFilter(
            @Value("${REVIEWBOT_REVIEWER_TOKEN:}") String token,
            @Value("${REVIEWBOT_REVIEWERS:}") String namedReviewers, ReviewBotProperties properties) {
        List<Reviewer> reviewers = new ArrayList<>();
        if (!token.isEmpty()) addReviewer(reviewers, "self-hosted-reviewer", token);
        if (!namedReviewers.isBlank()) {
            for (String pair : namedReviewers.split(",", -1)) {
                String[] parts = pair.strip().split("=", 2);
                if (parts.length != 2) throw new IllegalArgumentException("Use name=token entries in REVIEWBOT_REVIEWERS");
                addReviewer(reviewers, parts[0], parts[1]);
            }
        }
        if (reviewers.isEmpty() && "app".equalsIgnoreCase(properties.getGithub().getMode())) {
            throw new IllegalArgumentException("Configure a reviewer credential for GitHub App mode");
        }
        var filter = new OncePerRequestFilter() {
            @Override
            protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                    throws ServletException, IOException {
                if (!reviewers.isEmpty() && "POST".equals(request.getMethod())) {
                    String header = request.getHeader(HttpHeaders.AUTHORIZATION);
                    byte[] supplied = header == null ? new byte[0] : header.getBytes(StandardCharsets.UTF_8);
                    String actor = null;
                    for (Reviewer reviewer : reviewers) {
                        if (MessageDigest.isEqual(reviewer.authorization(), supplied)) actor = reviewer.name();
                    }
                    if (actor == null) {
                        response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
                        response.sendError(HttpServletResponse.SC_UNAUTHORIZED);
                        return;
                    }
                    request.setAttribute(AUTHENTICATED_REVIEWER, actor);
                }
                chain.doFilter(request, response);
            }
        };
        var registration = new FilterRegistrationBean<OncePerRequestFilter>(filter);
        registration.addUrlPatterns("/api/drafts/*", "/api/patch-reviews", "/api/patch-reviews/*", "/api/workspace/*");
        return registration;
    }

    private static void addReviewer(List<Reviewer> reviewers, String name, String token) {
        if (!name.matches("[A-Za-z0-9_.-]{1,64}") || !token.matches("[A-Za-z0-9_-]{32,}")) {
            throw new IllegalArgumentException("Reviewer names must be URL-safe and tokens must contain at least 32 URL-safe characters");
        }
        byte[] expected = ("Bearer " + token).getBytes(StandardCharsets.UTF_8);
        if (reviewers.stream().anyMatch(reviewer -> reviewer.name().equals(name)
                || MessageDigest.isEqual(reviewer.authorization(), expected))) {
            throw new IllegalArgumentException("Each reviewer must have a unique name and token");
        }
        reviewers.add(new Reviewer(name, expected));
    }

    private record Reviewer(String name, byte[] authorization) {}
}
