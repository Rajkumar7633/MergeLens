package com.reviewbot.github;

import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.net.http.HttpClient;
import java.nio.file.Path;
import java.time.Duration;

public final class GithubConnection {
    private GithubConnection() {
    }

    public static HttpGithubClient open(String baseUrl, String appId, String keyPath, long installationId) {
        if (keyPath == null || keyPath.isBlank()) {
            throw new IllegalArgumentException("GITHUB_PRIVATE_KEY_PATH is required");
        }
        var requests = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5)).build());
        requests.setReadTimeout(Duration.ofSeconds(10));
        var rest = RestClient.builder().baseUrl(baseUrl).requestFactory(requests).build();
        var auth = new GithubAppAuthenticator(appId, PemKeys.read(Path.of(keyPath)), rest);
        return new HttpGithubClient(baseUrl, auth, installationId);
    }
}
