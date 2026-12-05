package com.reviewbot.github;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.jsonwebtoken.Jwts;
import org.springframework.web.client.RestClient;

import java.security.PrivateKey;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Date;
import java.util.concurrent.ConcurrentHashMap;

public final class GithubAppAuthenticator {
    private final String appId;
    private final PrivateKey privateKey;
    private final RestClient restClient;
    private final ConcurrentHashMap<Long, CachedToken> cache = new ConcurrentHashMap<>();

    public GithubAppAuthenticator(String appId, PrivateKey privateKey, RestClient restClient) {
        this.appId = appId;
        this.privateKey = privateKey;
        this.restClient = restClient;
    }

    public String installationToken(long installationId) {
        CachedToken cached = cache.get(installationId);
        if (cached != null && cached.expiresAt().isAfter(Instant.now().plusSeconds(60))) {
            return cached.token();
        }
        synchronized (this) {
            cached = cache.get(installationId);
            if (cached != null && cached.expiresAt().isAfter(Instant.now().plusSeconds(60))) {
                return cached.token();
            }
            TokenResponse response = restClient.post()
                    .uri("/app/installations/{id}/access_tokens", installationId)
                    .header("Authorization", "Bearer " + signJwt())
                    .header("Accept", "application/vnd.github+json")
                    .header("X-GitHub-Api-Version", "2022-11-28")
                    .retrieve()
                    .body(TokenResponse.class);
            if (response == null || response.token() == null) {
                throw new GithubException(502, "GitHub did not return an installation token");
            }
            Instant expires = response.expiresAt() == null
                    ? Instant.now().plus(50, ChronoUnit.MINUTES)
                    : response.expiresAt();
            cache.put(installationId, new CachedToken(response.token(), expires));
            return response.token();
        }
    }

    public String signJwt() {
        Instant issued = Instant.now().minusSeconds(30);
        Instant expires = issued.plus(8, ChronoUnit.MINUTES);
        return Jwts.builder()
                .issuer(appId)
                .issuedAt(Date.from(issued))
                .expiration(Date.from(expires))
                .signWith(privateKey, Jwts.SIG.RS256)
                .compact();
    }

    private record CachedToken(String token, Instant expiresAt) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record TokenResponse(String token, @JsonProperty("expires_at") Instant expiresAt) {
    }
}
