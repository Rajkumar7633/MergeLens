package com.reviewbot.api;

import com.reviewbot.common.config.ReviewBotProperties;
import com.reviewbot.common.persistence.DecisionRepository;
import com.reviewbot.common.persistence.ReviewDraftRepository;
import com.reviewbot.github.GithubConnection;
import com.reviewbot.github.GithubException;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api")
class WorkspaceController {
    private final PatchReviews patches;
    private final JdbcTemplate jdbc;
    private final ReviewBotProperties properties;
    private final ReviewDraftRepository drafts;
    private final DecisionRepository decisions;

    WorkspaceController(PatchReviews patches, JdbcTemplate jdbc, ReviewBotProperties properties,
                        ReviewDraftRepository drafts, DecisionRepository decisions) {
        this.patches = patches;
        this.jdbc = jdbc;
        this.properties = properties;
        this.drafts = drafts;
        this.decisions = decisions;
    }

    @GetMapping("/workspace/setup")
    Map<String, String> setup() {
        return Map.of("githubMode", properties.getGithub().getMode(), "reviewProvider", properties.getLlm().getProvider());
    }

    @PostMapping("/workspace/session")
    Map<String, String> session(@RequestAttribute(name = DecisionAuthorization.AUTHENTICATED_REVIEWER, required = false) String actor) {
        return Map.of("reviewer", actor == null ? "local-reviewer" : actor);
    }

    @PostMapping(value = "/patch-reviews", consumes = MediaType.TEXT_PLAIN_VALUE)
    ResponseEntity<Map<String, UUID>> upload(@RequestParam(required = false) String title, HttpServletRequest request) throws IOException {
        byte[] bytes = request.getInputStream().readNBytes(PatchReviews.MAX_BYTES + 1);
        if (bytes.length > PatchReviews.MAX_BYTES) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "Patch exceeds 512 KiB.");
        }
        try {
            return accepted(patches.submit(StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString(), title));
        } catch (CharacterCodingException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Patch must be UTF-8.");
        }
    }

    @PostMapping("/patch-reviews/sample")
    ResponseEntity<Map<String, UUID>> sample() throws IOException {
        String patch = Files.readString(Path.of(properties.getGithub().getFixtureRoot(), "pr-12.diff"));
        return accepted(patches.submit(patch, "Sample review"));
    }

    @GetMapping("/workspace/inbox")
    List<InboxEntry> inbox() {
        return jdbc.query("""
                SELECT r.id, p.repo, p.head_branch,
                    coalesce(string_agg(DISTINCT f.severity, ','), '') AS severities
                FROM review_runs r
                JOIN pull_requests p ON p.id = r.pr_id
                LEFT JOIN findings f ON f.run_id = r.id
                GROUP BY r.id, p.repo, p.head_branch
                """, (rs, row) -> {
            String severity = rs.getString("severities");
            return new InboxEntry(rs.getObject("id", UUID.class), rs.getString("repo"), rs.getString("head_branch"),
                    severity.isEmpty() ? List.of() : List.of(severity.split(",")));
        });
    }

    @GetMapping("/repositories")
    List<RepositoryView> repositories() {
        return jdbc.query("""
                SELECT p.repo, max(w.latest_delivery) AS last_delivery,
                    max(r.started_at) AS last_review,
                    count(d.id) FILTER (WHERE d.status = 'PENDING_APPROVAL') AS pending
                FROM pull_requests p
                LEFT JOIN review_runs r ON r.pr_id = p.id
                LEFT JOIN review_drafts d ON d.run_id = r.id
                LEFT JOIN (SELECT repo, max(created_at) AS latest_delivery FROM webhook_receipts GROUP BY repo) w ON w.repo = p.repo
                GROUP BY p.repo ORDER BY max(r.started_at) DESC NULLS LAST, p.repo
                """, (rs, row) -> new RepositoryView(rs.getString("repo"), instant(rs.getTimestamp("last_delivery")),
                instant(rs.getTimestamp("last_review")), rs.getLong("pending")));
    }

    @PostMapping("/workspace/github-test")
    ConnectionView testGithub(@RequestParam String repo) {
        if (!repo.matches("[A-Za-z0-9_.-]{1,100}/[A-Za-z0-9_.-]{1,100}")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Use the GitHub repository name owner/repo.");
        }
        var github = properties.getGithub();
        if (!"app".equalsIgnoreCase(github.getMode())) {
            return new ConnectionView(false, "Switch to GitHub App mode and configure the App credentials.", null);
        }
        try {
            GithubConnection.open(github.getApiBaseUrl(), github.getAppId(), github.getPrivateKeyPath(), github.getInstallationId()).verifyRepositoryInstallation(repo);
            Instant last = instant(jdbc.queryForObject("SELECT max(created_at) FROM webhook_receipts WHERE lower(repo) = lower(?)",
                    Timestamp.class, repo));
            return new ConnectionView(true, last == null ? "Repository access verified. No PR webhook received yet."
                    : "Repository access and PR webhook verified.", last);
        } catch (GithubException ex) {
            return new ConnectionView(false, "GitHub denied the connection (" + ex.status() + "). Check the installation and repository permissions.", null);
        } catch (RuntimeException ex) {
            return new ConnectionView(false, "Could not connect. Check the App ID, installation ID, and private key configuration.", null);
        }
    }

    @GetMapping("/drafts/{id}/export")
    ResponseEntity<?> export(@PathVariable UUID id, @RequestParam(defaultValue = "markdown") String format) {
        var draft = drafts.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        return switch (format) {
            case "markdown" -> ResponseEntity.ok().contentType(MediaType.parseMediaType("text/markdown; charset=UTF-8"))
                    .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=review-" + id + ".md").body(draft.getBody());
            case "json" -> ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON)
                    .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=review-" + id + ".json")
                    .body(Map.of("id", id, "runId", draft.getRunId(), "status", draft.getStatus(), "body", draft.getBody(),
                            "summary", draft.getSummary(), "recommendation", draft.getRecommendation(),
                            "findings", FindingSelection.options(draft), "decisions", audit(id)));
            default -> throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Use markdown or json.");
        };
    }

    @GetMapping("/drafts/{id}/audit")
    List<AuditEntry> audit(@PathVariable UUID id) {
        var draft = drafts.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        return decisions.findByRunIdOrderByCreatedAtAsc(draft.getRunId()).stream()
                .map(entry -> new AuditEntry(entry.getActor(), entry.getAction().name(), entry.getCreatedAt())).toList();
    }

    private static Instant instant(Timestamp time) {
        return time == null ? null : time.toInstant();
    }

    private static ResponseEntity<Map<String, UUID>> accepted(UUID id) {
        return ResponseEntity.accepted().location(URI.create("/api/runs/" + id)).body(Map.of("runId", id));
    }

    record InboxEntry(UUID runId, String repository, String branch, List<String> severities) {}
    record RepositoryView(String repository, Instant lastDelivery, Instant lastReview, long pending) {}
    record ConnectionView(boolean connected, String message, Instant lastDelivery) {}
    record AuditEntry(String reviewer, String action, Instant at) {}
}
