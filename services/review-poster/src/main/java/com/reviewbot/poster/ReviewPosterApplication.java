package com.reviewbot.poster;

import com.reviewbot.common.config.ReviewBotProperties;
import com.reviewbot.github.FixtureGithubClient;
import com.reviewbot.github.GithubAppAuthenticator;
import com.reviewbot.github.GithubClient;
import com.reviewbot.github.HttpGithubClient;
import com.reviewbot.github.PemKeys;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.nio.file.Path;
import java.time.Duration;

@SpringBootApplication
public class ReviewPosterApplication {
    public static void main(String[] args) {
        SpringApplication.run(ReviewPosterApplication.class, args);
    }

    @Bean
    GithubClient githubClient(ReviewBotProperties properties) {
        var github = properties.getGithub();
        if ("app".equalsIgnoreCase(github.getMode())) {
            var key = PemKeys.read(Path.of(github.getPrivateKeyPath()));
            var requests = new SimpleClientHttpRequestFactory();
            requests.setConnectTimeout(Duration.ofSeconds(5));
            requests.setReadTimeout(Duration.ofSeconds(15));
            var rest = RestClient.builder().baseUrl(github.getApiBaseUrl()).requestFactory(requests).build();
            return new HttpGithubClient(github.getApiBaseUrl(), new GithubAppAuthenticator(github.getAppId(), key, rest),
                    github.getInstallationId());
        }
        return new FixtureGithubClient(Path.of(github.getFixtureRoot()));
    }
}
