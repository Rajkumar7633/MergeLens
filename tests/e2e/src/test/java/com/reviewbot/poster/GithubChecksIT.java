package com.reviewbot.poster;

import com.fasterxml.jackson.databind.JsonNode;
import com.reviewbot.common.config.ReviewBotProperties;
import com.reviewbot.common.json.Jsons;
import com.reviewbot.common.model.DecisionAction;
import com.reviewbot.common.persistence.DecisionEntity;
import com.reviewbot.common.persistence.DecisionRepository;
import com.reviewbot.github.GithubAppAuthenticator;
import com.reviewbot.github.HttpGithubClient;
import com.sun.net.httpserver.HttpServer;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class GithubChecksIT {
    @Test
    void reportsProgressAndPublishesApprovedAnnotationsOnce() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var writes = new CopyOnWriteArrayList<JsonNode>();
        var remote = new AtomicReference<JsonNode>();
        UUID run = UUID.randomUUID();
        UUID pr = UUID.randomUUID();
        UUID draft = UUID.randomUUID();
        server.createContext("/repos/o/r/", exchange -> {
            try (exchange) {
                String result;
                if ("GET".equals(exchange.getRequestMethod())) {
                    JsonNode current = remote.get();
                    result = current == null ? "{\"check_runs\":[]}" : "{\"check_runs\":[" + current + "]}";
                } else {
                    var payload = Jsons.read(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8), JsonNode.class);
                    writes.add(payload);
                    result = Jsons.write(Map.of("id", 50, "external_id", run.toString(), "output", payload.path("output")));
                    remote.set(Jsons.read(result, JsonNode.class));
                }
                byte[] bytes = result.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
        server.start();
        try (var pg = EmbeddedPostgres.builder().start()) {
            var dataSource = pg.getPostgresDatabase();
            Flyway.configure().dataSource(dataSource).load().migrate();
            var jdbc = new JdbcTemplate(dataSource);
            jdbc.update("INSERT INTO pull_requests (id, repo, pr_number, head_sha, status, created_at, updated_at) VALUES (?, 'o/r', 1, 'head', 'OPEN', now(), now())", pr);
            jdbc.update("INSERT INTO review_runs (id, pr_id, head_sha, status, started_at, updated_at) VALUES (?, ?, 'head', 'PLANNING', now(), now())", run, pr);
            jdbc.update("INSERT INTO github_review_checks (run_id) VALUES (?)", run);
            var auth = mock(GithubAppAuthenticator.class);
            when(auth.installationToken(42)).thenReturn("test-token");
            var client = new HttpGithubClient("http://127.0.0.1:" + server.getAddress().getPort(), auth, 42);
            var decisions = mock(DecisionRepository.class);
            var approval = new DecisionEntity();
            approval.setActor("alice");
            approval.setAction(DecisionAction.APPROVE);
            when(decisions.findByDraftIdAndFencingToken(draft, 1L)).thenReturn(Optional.of(approval));
            var properties = new ReviewBotProperties();
            properties.getGithub().setMode("app");
            properties.getGithub().setAppId("7");
            var sync = new GithubChecks(jdbc, new DataSourceTransactionManager(dataSource), client, decisions,
                    properties, true, "http://localhost:5173");
            sync.sync();
            assertEquals("queued", writes.getFirst().path("status").asText());
            assertEquals(run.toString(), writes.getFirst().path("external_id").asText());
            jdbc.update("""
                    INSERT INTO review_drafts (id, run_id, status, summary, recommendation, body, inline_comments, created_at, updated_at)
                    VALUES (?, ?, 'PENDING_APPROVAL', 'Summary', 'WARN', 'Draft',
                    '[{"path":"Config.java","line":1,"body":"Review this change"}]' , now(), now())
                    """, draft, run);
            jdbc.update("UPDATE review_runs SET status = 'PENDING_APPROVAL' WHERE id = ?", run);
            sync.sync();
            assertEquals("Awaiting approval", writes.get(1).path("output").path("title").asText());
            assertFalse(writes.get(1).path("output").has("annotations"));

            jdbc.update("UPDATE review_runs SET status = 'POSTED', fencing_token = 1 WHERE id = ?", run);
            jdbc.update("UPDATE review_drafts SET status = 'POSTED', fencing_token = 1 WHERE id = ?", draft);
            sync.sync();
            assertEquals("neutral", writes.get(2).path("conclusion").asText());
            assertEquals(1, writes.get(2).path("output").path("annotations").size());
            assertTrue(writes.get(2).path("details_url").asText().contains(draft.toString()));

            jdbc.update("UPDATE github_review_checks SET synced_state = NULL WHERE run_id = ?", run);
            sync.sync();
            assertEquals(3, writes.size(), "a confirmed remote write is recovered without duplicating annotations");
            assertEquals("POSTED:1:POSTED", jdbc.queryForObject("SELECT synced_state FROM github_review_checks WHERE run_id = ?", String.class, run));
        } finally {
            server.stop(0);
        }
    }
}
