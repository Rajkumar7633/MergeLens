package com.reviewbot.orchestrator;

import com.reviewbot.common.config.ReviewBotProperties;
import com.reviewbot.github.FixtureGithubClient;
import com.reviewbot.github.GithubAppAuthenticator;
import com.reviewbot.github.GithubClient;
import com.reviewbot.github.HttpGithubClient;
import com.reviewbot.github.PemKeys;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;

import java.nio.file.Path;

@Configuration
public class GithubClientConfig {
    @Bean
    public GithubClient githubClient(ReviewBotProperties properties) {
        var github = properties.getGithub();
        if ("app".equalsIgnoreCase(github.getMode())) {
            if (github.getPrivateKeyPath() == null || github.getPrivateKeyPath().isBlank()) {
                throw new IllegalStateException("GITHUB_PRIVATE_KEY_PATH is required when reviewbot.github.mode=app");
            }
            var key = PemKeys.read(Path.of(github.getPrivateKeyPath()));
            var rest = RestClient.builder().baseUrl(github.getApiBaseUrl()).build();
            var auth = new GithubAppAuthenticator(github.getAppId(), key, rest);
            return new HttpGithubClient(github.getApiBaseUrl(), auth, github.getInstallationId());
        }
        return new FixtureGithubClient(Path.of(github.getFixtureRoot()));
    }

    @Bean
    public DiffChunker diffChunker() {
        return new DiffChunker();
    }

    @Bean
    public ChangePlanner changePlanner() {
        return new ChangePlanner();
    }

    @Bean
    public FindingAggregator findingAggregator() {
        return new FindingAggregator();
    }
}
