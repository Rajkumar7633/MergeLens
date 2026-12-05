package com.reviewbot.e2e;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.reviewbot.api.ReviewApiApplication;
import com.reviewbot.feedback.FeedbackApplication;
import com.reviewbot.gateway.WebhookGatewayApplication;
import com.reviewbot.github.FixtureGithubClient;
import com.reviewbot.github.GithubClient;
import com.reviewbot.github.GithubException;
import com.reviewbot.orchestrator.OrchestratorApplication;
import com.reviewbot.poster.ReviewPosterApplication;
import com.reviewbot.worker.AgentWorkerApplication;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.kafka.test.EmbeddedKafkaKraftBroker;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.OptionalLong;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.spy;

/**
 * Boots every service in one JVM against an embedded KRaft broker and an embedded PostgreSQL, then drives
 * a signed GitHub webhook through planning, the five agents, aggregation, human approval and posting.
 * GitHub is the fixture client, so the "post" lands in posted.json inside a temp copy of demo/fixtures.
 */
class FullPipelineIT {
    private static final String SECRET = "e2e-webhook-secret";
    private static final String REVIEWER_TOKEN = "reviewbot-e2e-reviewer-token-only-for-tests";
    private static final String REPO = "acme/review-bot-demo";
    private static final String NAMED_TOKEN = "integration-alice-reviewer-token-1234";
    private static final String HEAD_SHA = "abc123def4567890abc123def4567890abc123de";
    private static final Duration PIPELINE_TIMEOUT = Duration.ofSeconds(240);
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final HttpClient HTTP = HttpClient.newHttpClient();

    private static EmbeddedPostgres postgres;
    private static EmbeddedKafkaKraftBroker kafka;
    private static Path fixtures;
    private static final List<ConfigurableApplicationContext> contexts = new ArrayList<>();
    private static int gatewayPort;
    private static int apiPort;
    private static ConfigurableApplicationContext poster;
    private static final AtomicInteger REVIEW_REQUESTS = new AtomicInteger();
    private static final AtomicInteger REVIEW_LOOKUPS = new AtomicInteger();
    private static final AtomicInteger STATUS_REQUESTS = new AtomicInteger();

    @BeforeAll
    static void startEverything() throws IOException {
        postgres = EmbeddedPostgres.builder().start();
        kafka = new EmbeddedKafkaKraftBroker(1, 3);
        kafka.brokerProperty("group.initial.rebalance.delay.ms", "0");
        kafka.brokerProperty("auto.create.topics.enable", "false");
        kafka.afterPropertiesSet();
        fixtures = copyFixtures();

        contexts.add(start(OrchestratorApplication.class, "orchestrator", null));
        for (String agent : List.of("security", "performance", "design", "test", "verifier")) {
            contexts.add(start(AgentWorkerApplication.class, "agent-" + agent, agent));
        }
        contexts.add(start(FeedbackApplication.class, "feedback", null));
        startPoster();
        ConfigurableApplicationContext api = start(ReviewApiApplication.class, "review-api", null);
        contexts.add(api);
        apiPort = port(api);
        ConfigurableApplicationContext gateway = start(WebhookGatewayApplication.class, "webhook-gateway", null);
        contexts.add(gateway);
        gatewayPort = port(gateway);
    }

    @AfterAll
    static void stopEverything() throws IOException {
        for (int i = contexts.size() - 1; i >= 0; i--) {
            contexts.get(i).close();
        }
        if (kafka != null) {
            kafka.destroy();
        }
        if (postgres != null) {
            postgres.close();
        }
    }

    @Test
    void postsApprovedCurrentDraftsAndRejectsOutdatedOnes() throws Exception {
        String delivery = UUID.randomUUID().toString();
        byte[] payload = pullRequestEvent("opened", HEAD_SHA);

        assertEquals(401, webhook(delivery, payload, "sha256=" + "0".repeat(64)).statusCode(), "unsigned delivery is rejected");
        HttpResponse<String> accepted = webhook(delivery, payload, sign(payload));
        assertEquals(202, accepted.statusCode());
        HttpResponse<String> duplicate = webhook(delivery, payload, sign(payload));
        assertEquals(202, duplicate.statusCode());
        assertEquals("true", duplicate.headers().firstValue("X-Deduped").orElse(""), "redelivery is deduplicated");

        JsonNode draft = await("a draft waiting for approval", () -> {
            JsonNode drafts = getJson("/api/drafts/pending");
            return drafts.size() == 1 ? drafts.get(0) : null;
        });
        String body = draft.path("body").asText();
        assertEquals("FAIL", draft.path("recommendation").asText());
        for (String planted : List.of("sql_injection", "hardcoded_secret", "n_plus_one", "layering")) {
            assertTrue(body.contains(planted), "draft is missing " + planted + ":\n" + body);
        }
        assertFalse(Files.exists(fixtures.resolve("posted.json")), "nothing is posted before a human approves");

        String runId = draft.path("runId").asText();
        JsonNode progress = getJson("/api/runs/" + runId);
        assertTrue(progress.path("finished").asBoolean());
        Set<String> agents = new TreeSet<>();
        progress.path("tasks").forEach(task -> {
            agents.add(task.path("agent").asText());
            assertEquals("COMPLETED", task.path("status").asText(), "task " + task);
        });
        assertEquals(Set.of("design", "performance", "security", "test", "verifier"), agents);
        assertTrue(queryString("SELECT rules::text FROM review_runs WHERE id = '" + runId + "'").contains("**/generated/**"),
                "the base-branch .review.yml was applied and recorded on the run");
        assertEquals(2L, queryLong("SELECT count(*) FROM tool_calls WHERE run_id = '" + runId + "' AND tool_name = 'run_tests'"),
                "one source check request for each of the fixture's two changed files");
        assertEquals(2L, queryLong("SELECT count(DISTINCT task_id) FROM tool_calls WHERE run_id = '" + runId + "' AND tool_name = 'run_tests'"),
                "each check belongs to a different task");

        String draftPath = "/api/drafts/" + draft.path("id").asText();
        assertEquals(401, post(draftPath + "/approve", "{}", null).statusCode());
        assertEquals(401, post(draftPath + "/dismiss", "{}", "wrong-token").statusCode());
        assertFalse(Files.exists(fixtures.resolve("posted.json")));
        JsonNode options = getJson(draftPath).path("findingOptions");
        String layering = "";
        for (JsonNode option : options) {
            if ("layering".equals(option.path("category").asText())) {
                layering = option.path("id").asText();
            }
        }
        assertFalse(layering.isBlank());
        String selected = JSON.writeValueAsString(java.util.Map.of("findings",
                List.of(java.util.Map.of("id", layering, "message", "Move the repository call into the service layer."))));
        assertEquals(401, post(draftPath + "/preview", selected, null).statusCode());
        assertEquals(400, post(draftPath + "/approve", "{\"findings\":[{\"id\":\"" + UUID.randomUUID() + "\"}]}",
                REVIEWER_TOKEN).statusCode());
        HttpResponse<String> previewResponse = post(draftPath + "/preview", selected, REVIEWER_TOKEN);
        assertEquals(200, previewResponse.statusCode(), previewResponse.body());
        JsonNode preview = JSON.readTree(previewResponse.body());
        assertEquals("WARN", preview.path("recommendation").asText());
        assertEquals(1, preview.path("inlineComments").size());
        assertTrue(preview.path("body").asText().contains("Move the repository call into the service layer."));
        assertFalse(preview.path("body").asText().contains("sql_injection"));
        assertFalse(Files.exists(fixtures.resolve("posted.json")));
        HttpResponse<String> approved = post(draftPath + "/approve", selected, REVIEWER_TOKEN);
        assertEquals(200, approved.statusCode(), approved.body());
        assertEquals(409, post(draftPath + "/dismiss", "{}", REVIEWER_TOKEN).statusCode());
        assertEquals("self-hosted-reviewer", queryString("SELECT actor FROM decisions WHERE run_id = '" + runId + "'"));

        await("fixture GitHub to accept the review before the worker stops", () -> {
            Path file = fixtures.resolve("posted.json");
            return Files.exists(file) && JSON.readTree(Files.readString(file)).size() == 1 ? Boolean.TRUE : null;
        });
        assertEquals(0L, queryLong("SELECT count(github_review_id) FROM review_drafts WHERE run_id = '" + runId + "'"));
        assertEquals(1L, queryLong("SELECT count(posting_marker) FROM review_drafts WHERE run_id = '" + runId + "'"));
        assertEquals("RECONCILIATION", getJson(draftPath).path("draft").path("postingPhase").asText());
        poster.close();
        contexts.remove(poster);
        try (Connection connection = postgres.getPostgresDatabase().getConnection();
             var expire = connection.prepareStatement("UPDATE review_drafts SET posting_lease_until = now() WHERE run_id = ?")) {
            expire.setObject(1, UUID.fromString(runId));
            assertEquals(1, expire.executeUpdate());
        }
        startPoster();

        JsonNode posts = await("the review to be posted to the fixture GitHub", () -> {
            Path file = fixtures.resolve("posted.json");
            if (!Files.exists(file)) {
                return null;
            }
            JsonNode node = JSON.readTree(Files.readString(file));
            return node.size() >= 2 ? node : null;
        });
        JsonNode review = posts.get(0);
        assertEquals(REPO, review.path("repo").asText());
        assertEquals(HEAD_SHA, review.path("commitId").asText());
        assertTrue(review.path("body").asText().startsWith(preview.path("body").asText() + "\n\n<!-- reviewbot-post:"));
        JsonNode approvedComments = JSON.readTree(queryString("SELECT inline_comments FROM review_drafts WHERE run_id = '" + runId + "'"));
        assertEquals(preview.path("inlineComments"), approvedComments);
        assertEquals(approvedComments.size(), review.path("comments").asInt());
        assertEquals("pending", posts.get(1).path("state").asText());

        await("the draft and run to be marked posted", () ->
                "POSTED".equals(queryString("SELECT status FROM review_drafts WHERE run_id = '" + runId + "'"))
                        && "POSTED".equals(queryString("SELECT status FROM review_runs WHERE id = '" + runId + "'"))
                        ? Boolean.TRUE : null);
        assertEquals("POSTED", getJson(draftPath).path("draft").path("postingPhase").asText());
        assertNotNull(queryString("SELECT github_review_id::text FROM review_drafts WHERE run_id = '" + runId + "'"));
        assertEquals(1, REVIEW_REQUESTS.get(), "the worker restart does not submit the review twice");
        assertEquals(2, REVIEW_LOOKUPS.get(), "an initially invisible review is looked up again without reposting");
        assertEquals(2, STATUS_REQUESTS.get(), "a transient status failure only repeats the status call");
        String feedbackForRun = " FROM feedback f JOIN decisions d ON d.id = f.decision_id WHERE d.run_id = '" + runId + "'";
        await("feedback for all eligible findings", () ->
                queryLong("SELECT count(*)" + feedbackForRun) == options.size() ? Boolean.TRUE : null);
        assertEquals(layering, queryString("SELECT f.finding_id::text" + feedbackForRun + " AND f.helpful"));
        assertEquals(options.size() - 1, queryLong("SELECT count(*)" + feedbackForRun + " AND NOT f.helpful"));

        String secondHead = "2".repeat(40);
        moveFixtureHead(secondHead);
        deliver("synchronize", secondHead);
        String secondDraft = pendingDraftPath();
        JsonNode context = getJson(secondDraft + "/context");
        assertEquals(Files.readString(fixtures.resolve("pr-12.diff")), context.path("patch").asText());
        assertEquals(HEAD_SHA, context.path("changes").path("previousHead").asText());
        assertEquals(0, context.path("changes").path("added").size());
        assertEquals(0, context.path("changes").path("resolved").size());
        assertTrue(context.path("changes").path("open").size() > 0);

        JsonNode beforeRetry = getJson(secondDraft).path("draft");
        String secondRun = beforeRetry.path("runId").asText();
        long oldRevision = beforeRetry.path("fencingToken").asLong();
        String failedTask = queryString("SELECT id::text FROM agent_tasks WHERE run_id = '" + secondRun
                + "' AND agent = 'security' ORDER BY chunk_index LIMIT 1");
        String untouchedTasks = "SELECT md5(string_agg(id::text || status || updated_at::text, ',' ORDER BY id)) "
                + "FROM agent_tasks WHERE run_id = '" + secondRun + "' AND id <> '" + failedTask + "'";
        String beforeTasks = queryString(untouchedTasks);
        try (Connection connection = postgres.getPostgresDatabase().getConnection();
             var fail = connection.prepareStatement("UPDATE agent_tasks SET status = 'TIMED_OUT' WHERE id = ?")) {
            fail.setObject(1, UUID.fromString(failedTask));
            assertEquals(1, fail.executeUpdate());
        }
        assertEquals("security", getJson(secondDraft + "/context").path("retryableAgents").get(0).asText());
        assertEquals(401, post(secondDraft + "/retry/security", "{}", null).statusCode());
        assertEquals(409, post(secondDraft + "/retry/performance", "{}", REVIEWER_TOKEN).statusCode());
        assertEquals(202, post(secondDraft + "/retry/security", "{}", REVIEWER_TOKEN).statusCode());
        await("the same draft to be refreshed after retry", () -> {
            JsonNode retried = getJson(secondDraft).path("draft");
            return "PENDING_APPROVAL".equals(retried.path("status").asText())
                    && retried.path("fencingToken").asLong() > oldRevision ? retried : null;
        });
        assertEquals("COMPLETED", queryString("SELECT status FROM agent_tasks WHERE id = '" + failedTask + "'"));
        assertEquals(beforeTasks, queryString(untouchedTasks));
        assertTrue(getJson(secondDraft + "/context").path("retryableAgents").isEmpty());
        assertEquals(409, post(secondDraft + "/approve", "{\"revision\":" + oldRevision + "}", REVIEWER_TOKEN).statusCode());

        String thirdHead = "3".repeat(40);
        moveFixtureHead(thirdHead);
        deliver("ready_for_review", "1".repeat(40));
        deliver("synchronize", thirdHead);
        await("the previous draft to be superseded", () ->
                "SUPERSEDED".equals(getJson(secondDraft).path("draft").path("status").asText()) ? Boolean.TRUE : null);
        assertEquals(409, post(secondDraft + "/approve", "{}", REVIEWER_TOKEN).statusCode());
        String thirdDraft = pendingDraftPath();
        assertNotEquals(secondDraft, thirdDraft);
        assertEquals(3L, queryLong("SELECT count(*) FROM review_runs"), "a delayed webhook cannot create another run");
        assertEquals(thirdHead, queryString("SELECT head_sha FROM pull_requests"), "a delayed webhook cannot roll back the PR head");

        moveFixtureHead("4".repeat(40));
        assertEquals(200, post(thirdDraft + "/approve", "{}", REVIEWER_TOKEN).statusCode());
        await("the poster to reject an outdated draft before the webhook is delivered", () ->
                "SUPERSEDED".equals(getJson(thirdDraft).path("draft").path("status").asText()) ? Boolean.TRUE : null);
        assertEquals(2, JSON.readTree(Files.readString(fixtures.resolve("posted.json"))).size(),
                "the outdated decision writes neither a review nor a commit status");
        exercisePatchWorkspace();
        assertEquals(0L, queryLong("SELECT count(*) FROM outbox WHERE status = 'DEAD'"), "no outbox message gave up");
    }

    private static void exercisePatchWorkspace() throws Exception {
        assertEquals(401, post("/api/patch-reviews/sample", "", null).statusCode());
        assertEquals("alice", JSON.readTree(post("/api/workspace/session", "{}", NAMED_TOKEN).body()).path("reviewer").asText());
        assertEquals("fixture", getJson("/api/workspace/setup").path("githubMode").asText());
        assertFalse(JSON.readTree(post("/api/workspace/github-test?repo=owner/repo", "{}", NAMED_TOKEN).body())
                .path("connected").asBoolean());

        var malformed = post("/api/patch-reviews", "invalid diff", NAMED_TOKEN, "text/plain");
        assertEquals(400, malformed.statusCode());
        assertEquals(413, post("/api/patch-reviews", "a".repeat(512 * 1024 + 1), NAMED_TOKEN, "text/plain").statusCode());
        var submission = post("/api/patch-reviews?title=Contract", """
                --- a/Config.java
                +++ b/Config.java
                @@ -0,0 +1,2 @@
                +class Config {
                +}
                """, NAMED_TOKEN, "text/plain");
        assertEquals(202, submission.statusCode(), submission.body());
        var sample = post("/api/patch-reviews/sample", "", NAMED_TOKEN);
        assertEquals(202, sample.statusCode(), sample.body());
        String runId = JSON.readTree(sample.body()).path("runId").asText();
        String runPath = sample.headers().firstValue("Location").orElseThrow();
        JsonNode sampleRun = await("sample patch draft", () -> {
            var progress = getJson(runPath);
            return progress.path("draftId").isTextual() ? progress : null;
        });
        assertEquals("Local patches", sampleRun.path("run").path("repo").asText());
        assertTrue(sampleRun.path("tasks").size() > 0);
        String path = "/api/drafts/" + sampleRun.path("draftId").asText();
        assertTrue(getJson(path + "/context").path("patch").asText().startsWith("diff --git"));
        assertTrue(getJson(path + "/export?format=json").path("findings").size() > 0);
        assertEquals(200, post(path + "/approve", "{}", NAMED_TOKEN).statusCode());
        assertEquals("FINALIZED", getJson(runPath).path("run").path("status").asText());
        assertEquals("alice", getJson(path + "/audit").get(0).path("reviewer").asText());
        assertTrue(getJson("/api/repositories").findValuesAsText("repository").contains("Local patches"));
        assertTrue(getJson("/api/workspace/inbox").findValuesAsText("runId").contains(runId));
        assertEquals(2, JSON.readTree(Files.readString(fixtures.resolve("posted.json"))).size(),
                "patch reviews do not send reviews to GitHub");
    }

    private static String pendingDraftPath() throws Exception {
        return await("the current head's draft", () -> {
            JsonNode pending = getJson("/api/drafts/pending");
            return pending.size() == 1 ? "/api/drafts/" + pending.get(0).path("id").asText() : null;
        });
    }

    private static void moveFixtureHead(String head) throws IOException {
        Path catalog = fixtures.resolve("catalog.json");
        JsonNode data = JSON.readTree(Files.readString(catalog));
        ((ObjectNode) data.path("repos").path(REPO).path("12")).put("headSha", head);
        Path replacement = Files.createTempFile(fixtures, "catalog-", ".json");
        JSON.writeValue(replacement.toFile(), data);
        Files.move(replacement, catalog, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }

    private static void deliver(String action, String head) throws Exception {
        byte[] payload = pullRequestEvent(action, head);
        assertEquals(202, webhook(UUID.randomUUID().toString(), payload, sign(payload)).statusCode());
    }

    private static ConfigurableApplicationContext start(Class<?> app, String name, String agentType) {
        List<String> args = new ArrayList<>(List.of(
                "--spring.config.name=e2e-" + name,
                "--spring.config.import=classpath:reviewbot-shared.yml",
                "--spring.application.name=" + name,
                "--spring.datasource.url=" + postgres.getJdbcUrl("postgres", "postgres"),
                "--spring.datasource.username=postgres",
                "--spring.datasource.password=postgres",
                "--spring.datasource.hikari.maximum-pool-size=4",
                "--spring.kafka.bootstrap-servers=" + kafka.getBrokersAsString(),
                "--spring.kafka.consumer.group-id=" + name,
                "--spring.kafka.consumer.properties.metadata.max.age.ms=1000",
                "--spring.data.redis.host=127.0.0.1",
                "--spring.data.redis.port=1",
                "--spring.jmx.enabled=false",
                "--server.port=0",
                "--management.tracing.enabled=false",
                "--management.otlp.metrics.export.enabled=false",
                "--logging.level.root=WARN",
                "--logging.level.com.reviewbot=INFO",
                "--reviewbot.webhook-secret=" + SECRET,
                "--REVIEWBOT_REVIEWER_TOKEN=" + REVIEWER_TOKEN,
                "--REVIEWBOT_REVIEWERS=alice=" + NAMED_TOKEN,
                "--reviewbot.redis.enabled=false",
                "--reviewbot.github.mode=fixture",
                "--reviewbot.github.fixture-root=" + fixtures,
                "--reviewbot.llm.provider=heuristic",
                "--reviewbot.outbox.delay-ms=100",
                "--reviewbot.posting.poll-ms=100",
                "--reviewbot.deadline.poll-ms=1000"));
        if (agentType != null) {
            args.add("--reviewbot.agent.type=" + agentType);
        }
        var builder = new SpringApplicationBuilder(app);
        if (app == ReviewPosterApplication.class) {
            builder.sources(PostingFaults.class);
        }
        return builder.run(args.toArray(String[]::new));
    }

    private static void startPoster() {
        poster = start(ReviewPosterApplication.class, "review-poster", null);
        contexts.add(poster);
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class PostingFaults {
        @Bean
        @Primary
        GithubClient faultingGithubClient() {
            var client = spy(new FixtureGithubClient(fixtures));
            doAnswer(invocation -> {
                int attempt = REVIEW_REQUESTS.incrementAndGet();
                Object reviewId = invocation.callRealMethod();
                if (attempt == 1) {
                    throw new AssertionError("simulated worker crash after GitHub accepted the review");
                }
                return reviewId;
            }).when(client).createReview(anyString(), anyLong(), anyString(), anyString(), anyList());
            doAnswer(invocation -> REVIEW_LOOKUPS.incrementAndGet() == 1 ? OptionalLong.empty() : invocation.callRealMethod())
                    .when(client).findReview(anyString(), anyLong(), anyString(), anyString());
            doAnswer(invocation -> {
                if (STATUS_REQUESTS.incrementAndGet() == 1) {
                    throw new GithubException(503, "simulated temporary status endpoint outage");
                }
                return invocation.callRealMethod();
            }).when(client).createStatus(anyString(), anyString(), anyString(), anyString(), anyString());
            return client;
        }
    }

    private static int port(ConfigurableApplicationContext context) {
        return Integer.parseInt(context.getEnvironment().getRequiredProperty("local.server.port"));
    }

    private static Path copyFixtures() throws IOException {
        Path source = repoRoot().resolve("demo/fixtures");
        Path target = Files.createTempDirectory("reviewbot-e2e-fixtures");
        try (Stream<Path> files = Files.walk(source)) {
            for (Path file : files.toList()) {
                Path destination = target.resolve(source.relativize(file).toString());
                if (Files.isDirectory(file)) {
                    Files.createDirectories(destination);
                } else if (!file.getFileName().toString().equals("posted.json")) {
                    Files.copy(file, destination);
                }
            }
        }
        return target;
    }

    private static Path repoRoot() {
        Path dir = Path.of("").toAbsolutePath();
        while (dir != null && !Files.exists(dir.resolve("demo/fixtures/catalog.json"))) {
            dir = dir.getParent();
        }
        if (dir == null) {
            throw new IllegalStateException("demo/fixtures/catalog.json not found");
        }
        return dir;
    }

    private static byte[] pullRequestEvent(String action, String head) {
        return """
                {"action":"%s","number":12,
                 "pull_request":{"number":12,"title":"Add item search",
                   "head":{"sha":"%s"},"base":{"sha":"0000000000000000000000000000000000000000"}},
                 "repository":{"full_name":"%s"},
                 "installation":{"id":42}}
                """.formatted(action, head, REPO).getBytes(StandardCharsets.UTF_8);
    }

    private static String sign(byte[] payload) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return "sha256=" + HexFormat.of().formatHex(mac.doFinal(payload));
    }

    private static HttpResponse<String> webhook(String delivery, byte[] payload, String signature) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + gatewayPort + "/webhooks/github"))
                .header("Content-Type", "application/json")
                .header("X-GitHub-Event", "pull_request")
                .header("X-GitHub-Delivery", delivery)
                .header("X-Hub-Signature-256", signature)
                .POST(HttpRequest.BodyPublishers.ofByteArray(payload))
                .build();
        return HTTP.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private static JsonNode getJson(String path) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + apiPort + path)).GET().build();
        HttpResponse<String> response = HTTP.send(request, HttpResponse.BodyHandlers.ofString());
        assertEquals(200, response.statusCode(), path + " -> " + response.body());
        return JSON.readTree(response.body());
    }

    private static HttpResponse<String> post(String path, String body, String token) throws Exception {
        return post(path, body, token, "application/json");
    }

    private static HttpResponse<String> post(String path, String body, String token, String contentType) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + apiPort + path))
                .header("Content-Type", contentType)
                .POST(HttpRequest.BodyPublishers.ofString(body));
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        return HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static <T> T await(String what, Callable<T> probe) throws Exception {
        Instant deadline = Instant.now().plus(PIPELINE_TIMEOUT);
        Exception last = null;
        while (Instant.now().isBefore(deadline)) {
            try {
                T value = probe.call();
                if (value != null) {
                    return value;
                }
            } catch (Exception ex) {
                last = ex;
            }
            Thread.sleep(250);
        }
        throw new AssertionError("timed out waiting for " + what + "\n" + diagnostics(), last);
    }

    private static String diagnostics() {
        StringBuilder out = new StringBuilder();
        for (String sql : List.of(
                "SELECT status || ' ' || coalesce(error, '') FROM review_runs",
                "SELECT agent || '#' || chunk_index || ' ' || status FROM agent_tasks ORDER BY agent",
                "SELECT topic || ' ' || status || ' ' || coalesce(last_error, '') FROM outbox WHERE status <> 'PUBLISHED'")) {
            try (Connection connection = postgres.getPostgresDatabase().getConnection();
                 Statement statement = connection.createStatement();
                 ResultSet rows = statement.executeQuery(sql)) {
                out.append(sql).append('\n');
                while (rows.next()) {
                    out.append("  ").append(rows.getString(1)).append('\n');
                }
            } catch (SQLException ex) {
                out.append("  query failed: ").append(ex.getMessage()).append('\n');
            }
        }
        return out.toString();
    }

    private static String queryString(String sql) throws SQLException {
        try (Connection connection = postgres.getPostgresDatabase().getConnection();
             Statement statement = connection.createStatement();
             ResultSet rows = statement.executeQuery(sql)) {
            return rows.next() ? rows.getString(1) : null;
        }
    }

    private static long queryLong(String sql) throws SQLException {
        try (Connection connection = postgres.getPostgresDatabase().getConnection();
             Statement statement = connection.createStatement();
             ResultSet rows = statement.executeQuery(sql)) {
            return rows.next() ? rows.getLong(1) : 0L;
        }
    }
}
