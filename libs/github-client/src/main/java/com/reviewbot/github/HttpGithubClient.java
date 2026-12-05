package com.reviewbot.github;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.net.http.HttpClient;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;

public final class HttpGithubClient implements GithubClient {
    private final RestClient restClient;
    private final GithubAppAuthenticator authenticator;
    private final long installationId;

    public HttpGithubClient(String apiBaseUrl, GithubAppAuthenticator authenticator, long installationId) {
        this.authenticator = authenticator;
        this.installationId = installationId;
        var http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5))
                .followRedirects(HttpClient.Redirect.NEVER).build();
        var requests = new JdkClientHttpRequestFactory(http);
        requests.setReadTimeout(Duration.ofSeconds(15));
        this.restClient = RestClient.builder().baseUrl(apiBaseUrl).requestFactory(requests).build();
    }

    public void verifyRepositoryInstallation(String repo) {
        Repo ref = Repo.parse(repo);
        var installation = restClient.get().uri("/repos/{owner}/{repo}/installation", ref.owner(), ref.name())
                .header("Authorization", "Bearer " + authenticator.signJwt())
                .header("Accept", "application/vnd.github+json")
                .header("X-GitHub-Api-Version", "2022-11-28")
                .retrieve().onStatus(HttpStatusCode::isError, (request, response) -> {
                    throw new GithubException(response.getStatusCode().value(), "GitHub App installation lookup failed");
                }).body(Installation.class);
        if (installation == null || installation.id() != installationId) {
            throw new GithubException(403, "Repository belongs to a different App installation");
        }
        exchange("GET", "/repos/{owner}/{repo}/pulls?per_page=1", "application/vnd.github+json",
                null, ref.owner(), ref.name());
    }

    @Override
    public OptionalLong findReview(String repo, long prNumber, String commitId, String marker) {
        Repo ref = Repo.parse(repo);
        int pageSize = 100;
        for (int page = 1; ; page++) {
            String response = exchange("GET", "/repos/{owner}/{repo}/pulls/{number}/reviews?per_page={size}&page={page}",
                    "application/vnd.github+json", null, ref.owner(), ref.name(), prNumber, pageSize, page);
            var reviews = Json.read(response, ListedReview[].class);
            if (reviews == null) {
                throw new GithubException(502, "GitHub returned no review list");
            }
            for (ListedReview review : reviews) {
                if (review.id() > 0 && commitId.equals(review.commitId()) && "COMMENTED".equals(review.state())
                        && review.body() != null && review.body().stripTrailing().endsWith(marker)) {
                    return OptionalLong.of(review.id());
                }
            }
            if (reviews.length < pageSize) {
                return OptionalLong.empty();
            }
        }
    }

    @Override
    public String getHeadSha(String repo, long prNumber) {
        Repo ref = Repo.parse(repo);
        String response = exchange("GET", "/repos/{owner}/{repo}/pulls/{number}", "application/vnd.github+json",
                null, ref.owner(), ref.name(), prNumber);
        var pullRequest = com.reviewbot.github.Json.read(response, PullRequestHead.class);
        String sha = pullRequest.head() == null ? null : pullRequest.head().sha();
        if (sha == null || sha.isBlank()) {
            throw new GithubException(502, "GitHub pull request response is missing the head SHA");
        }
        return sha;
    }

    @Override
    public String getDiff(String repo, long prNumber) {
        Repo ref = Repo.parse(repo);
        return exchange("GET", "/repos/{owner}/{repo}/pulls/{number}", "application/vnd.github.diff",
                null, ref.owner(), ref.name(), prNumber);
    }

    @Override
    public String getFile(String repo, String sha, String path) {
        Repo ref = Repo.parse(repo);
        String clean = path.startsWith("/") ? path.substring(1) : path;
        return exchange("GET", "/repos/{owner}/{repo}/contents/{path}?ref={sha}", "application/vnd.github.raw",
                null, ref.owner(), ref.name(), clean, sha);
    }

    @Override
    public long createReview(String repo, long prNumber, String commitId, String body, List<ReviewComment> comments) {
        Repo ref = Repo.parse(repo);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("commit_id", commitId);
        payload.put("body", body);
        payload.put("event", "COMMENT");
        payload.put("comments", comments.stream().map(comment -> Map.of(
                "path", comment.path(),
                "line", comment.line(),
                "side", "RIGHT",
                "body", comment.body()
        )).toList());
        String response = exchange("POST", "/repos/{owner}/{repo}/pulls/{number}/reviews",
                "application/vnd.github+json", payload, ref.owner(), ref.name(), prNumber);
        ReviewCreated created = com.reviewbot.github.Json.read(response, ReviewCreated.class);
        if (created == null || created.id() <= 0) {
            throw new GithubException(502, "GitHub did not confirm the review ID");
        }
        return created.id();
    }

    @Override
    public void createStatus(String repo, String sha, String state, String description, String context) {
        Repo ref = Repo.parse(repo);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("state", state);
        payload.put("description", description);
        payload.put("context", context);
        exchange("POST", "/repos/{owner}/{repo}/statuses/{sha}", "application/vnd.github+json",
                payload, ref.owner(), ref.name(), sha);
    }

    public Check findCheck(String repo, String sha, String appId, String externalId) {
        Repo ref = Repo.parse(repo);
        for (int page = 1; ; page++) {
            String response = exchange("GET",
                    "/repos/{owner}/{repo}/commits/{sha}/check-runs?app_id={appId}&check_name=ReviewBot&filter=all&per_page=100&page={page}",
                    "application/vnd.github+json", null, ref.owner(), ref.name(), sha, appId, page);
            var checks = Json.read(response, CheckList.class).checks();
            for (Check check : checks) {
                if (externalId.equals(check.externalId())) return check;
            }
            if (checks.size() < 100) return null;
        }
    }

    public long writeCheck(String repo, Long id, Map<String, Object> payload) {
        Repo ref = Repo.parse(repo);
        String response = id == null
                ? exchange("POST", "/repos/{owner}/{repo}/check-runs", "application/vnd.github+json",
                        payload, ref.owner(), ref.name())
                : exchange("PATCH", "/repos/{owner}/{repo}/check-runs/{id}", "application/vnd.github+json",
                        payload, ref.owner(), ref.name(), id);
        Check check = Json.read(response, Check.class);
        if (check.id() <= 0) throw new GithubException(502, "GitHub did not confirm the check ID");
        return check.id();
    }

    private String exchange(String method, String path, String accept, Object body, Object... uriVars) {
        GithubRateLimitException last = null;
        for (int attempt = 0; attempt < 3; attempt++) {
            String token = authenticator.installationToken(installationId);
            try {
                RestClient.RequestHeadersSpec<?> spec = switch (method) {
                    case "POST" -> restClient.post().uri(path, uriVars).body(body == null ? Map.of() : body);
                    case "PATCH" -> restClient.patch().uri(path, uriVars).body(body);
                    default -> restClient.get().uri(path, uriVars);
                };
                return spec.header("Authorization", "Bearer " + token)
                        .header("Accept", accept)
                        .header("X-GitHub-Api-Version", "2022-11-28")
                        .retrieve()
                        .onStatus(status -> status.value() == 404, (request, response) -> {
                            throw new GithubNotFoundException(path);
                        })
                        .onStatus(status -> status.value() == 403 || status.value() == 429, (request, response) -> {
                            String remaining = response.getHeaders().getFirst("X-RateLimit-Remaining");
                            if (response.getStatusCode().value() == 429 || "0".equals(remaining)) {
                                throw new GithubRateLimitException(retryAfter(response));
                            }
                            throw new GithubException(403, "GitHub denied the request for " + path);
                        })
                        .onStatus(HttpStatusCode::is5xxServerError, (request, response) -> {
                            throw new GithubException(response.getStatusCode().value(), "GitHub server error for " + path);
                        })
                        .body(String.class);
            } catch (GithubRateLimitException ex) {
                last = ex;
                sleep(ex.retryAfter());
            }
        }
        throw last == null ? new GithubRateLimitException(Duration.ZERO) : last;
    }

    private static Duration retryAfter(ClientHttpResponse response) throws IOException {
        String retryAfter = response.getHeaders().getFirst("Retry-After");
        if (retryAfter != null && !retryAfter.isBlank()) {
            try {
                return Duration.ofSeconds(Long.parseLong(retryAfter.trim()));
            } catch (NumberFormatException ignored) {
                return Duration.ofSeconds(2);
            }
        }
        String reset = response.getHeaders().getFirst("X-RateLimit-Reset");
        if (reset != null) {
            try {
                long epoch = Long.parseLong(reset.trim());
                long seconds = Math.max(1, epoch - Instant.now().getEpochSecond());
                return Duration.ofSeconds(Math.min(seconds, 30));
            } catch (NumberFormatException ignored) {
                return Duration.ofSeconds(2);
            }
        }
        return Duration.ofSeconds(2);
    }

    private static void sleep(Duration duration) {
        try {
            Thread.sleep(Math.min(duration.toMillis(), 30_000));
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new GithubException(429, "Interrupted while backing off from GitHub");
        }
    }

    private record Repo(String owner, String name) {
        static Repo parse(String repo) {
            String[] parts = repo.split("/");
            if (parts.length != 2 || parts[0].isBlank() || parts[1].isBlank()) {
                throw new IllegalArgumentException("Repository must be owner/name");
            }
            return new Repo(parts[0], parts[1]);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record CheckList(@JsonProperty("check_runs") List<Check> checks) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Check(long id, @JsonProperty("external_id") String externalId, CheckOutput output) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record CheckOutput(String text) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record Installation(long id) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record ReviewCreated(long id) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record ListedReview(long id, @JsonProperty("commit_id") String commitId,
                                String state, String body) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record PullRequestHead(Head head) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record Head(String sha) {
    }
}
