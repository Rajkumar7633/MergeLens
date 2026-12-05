package com.reviewbot.poster;

import com.reviewbot.common.config.ReviewBotProperties;
import com.reviewbot.common.hash.Fingerprint;
import com.reviewbot.common.json.Jsons;
import com.reviewbot.common.model.DecisionAction;
import com.reviewbot.common.persistence.DecisionRepository;
import com.reviewbot.github.HttpGithubClient;
import com.reviewbot.github.GithubClient;
import com.reviewbot.github.ReviewComment;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.PlatformTransactionManager;

import java.net.URI;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
class GithubChecks {
    private static final Logger log = LoggerFactory.getLogger(GithubChecks.class);
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final GithubClient github;
    private final DecisionRepository decisions;
    private final boolean enabled;
    private final String appId;
    private final String dashboard;

    GithubChecks(JdbcTemplate jdbc, PlatformTransactionManager transactions, GithubClient github, DecisionRepository decisions,
                 ReviewBotProperties properties, @Value("${REVIEWBOT_GITHUB_CHECKS_ENABLED:false}") boolean enabled,
                 @Value("${REVIEWBOT_DASHBOARD_URL:}") String dashboard) {
        this.jdbc = jdbc;
        this.tx = new TransactionTemplate(transactions);
        this.github = github;
        this.decisions = decisions;
        this.enabled = enabled && "app".equalsIgnoreCase(properties.getGithub().getMode());
        this.appId = properties.getGithub().getAppId();
        this.dashboard = dashboard.isBlank() ? "" : dashboard.strip().replaceFirst("/+$", "");
        if (this.enabled && !this.dashboard.isEmpty()) {
            URI uri = URI.create(this.dashboard);
            if (uri.getHost() == null || !List.of("http", "https").contains(uri.getScheme())
                    || uri.getRawUserInfo() != null || uri.getRawQuery() != null || uri.getRawFragment() != null) {
                throw new IllegalArgumentException("REVIEWBOT_DASHBOARD_URL must be a dashboard base URL");
            }
        }
    }

    @Scheduled(fixedDelayString = "${reviewbot.checks.poll-ms:3000}")
    void sync() {
        if (!enabled || !(github instanceof HttpGithubClient client)) return;
        tx.executeWithoutResult(status -> {
            var due = jdbc.query("""
                    SELECT c.run_id, c.github_id, r.status, r.head_sha, p.repo, d.id AS draft_id,
                        coalesce(d.status, '') AS draft_status, r.fencing_token, d.inline_comments,
                        r.status || ':' || r.fencing_token || ':' || coalesce(d.status, '') AS desired
                    FROM github_review_checks c
                    JOIN review_runs r ON r.id = c.run_id
                    JOIN pull_requests p ON p.id = r.pr_id
                    LEFT JOIN review_drafts d ON d.run_id = r.id
                    WHERE c.retry_at <= now() AND c.synced_state IS DISTINCT FROM
                        (r.status || ':' || r.fencing_token || ':' || coalesce(d.status, ''))
                    ORDER BY c.retry_at, c.run_id
                    LIMIT 1 FOR UPDATE OF c SKIP LOCKED
                    """, (rs, row) -> new CheckJob(rs.getObject("run_id", UUID.class), rs.getObject("github_id", Long.class),
                    rs.getString("status"), rs.getString("head_sha"), rs.getString("repo"),
                    rs.getObject("draft_id", UUID.class), rs.getString("draft_status"), rs.getLong("fencing_token"),
                    rs.getString("inline_comments"), rs.getString("desired")));
            for (CheckJob job : due) {
                try {
                    long remoteId = publish(client, job);
                    jdbc.update("UPDATE github_review_checks SET github_id = ?, synced_state = ?, retry_at = now() WHERE run_id = ?",
                            remoteId, job.desired(), job.runId());
                } catch (RuntimeException ex) {
                    jdbc.update("UPDATE github_review_checks SET retry_at = now() + interval '1 minute' WHERE run_id = ?", job.runId());
                    log.warn("GitHub Check update for run {} will retry ({})", job.runId(), ex.getClass().getSimpleName());
                }
            }
        });
    }

    private long publish(HttpGithubClient client, CheckJob job) {
        String externalId = job.runId().toString();
        String marker = "ReviewBot update " + Fingerprint.sha256(job.desired());
        var existing = client.findCheck(job.repo(), job.head(), appId, externalId);
        if (existing != null && existing.output() != null && marker.equals(existing.output().text())) return existing.id();
        Long id = existing == null ? job.githubId() : Long.valueOf(existing.id());

        var payload = new LinkedHashMap<String, Object>();
        if (id == null) {
            payload.put("name", "ReviewBot");
            payload.put("head_sha", job.head());
            payload.put("external_id", externalId);
        }
        if (!dashboard.isEmpty()) {
            payload.put("details_url", dashboard + "/?run=" + job.runId()
                    + (job.draftId() == null ? "" : "&draft=" + job.draftId()));
        }
        String phase = phase(job);
        String status = switch (phase) {
            case "Queued" -> "queued";
            case "Completed", "Dismissed", "Superseded", "Review failed", "Posting failed" -> "completed";
            default -> "in_progress";
        };
        payload.put("status", status);
        if ("completed".equals(status)) {
            payload.put("conclusion", switch (phase) {
                case "Superseded", "Dismissed" -> "cancelled";
                default -> "neutral";
            });
        }
        var output = new LinkedHashMap<String, Object>();
        output.put("title", phase);
        output.put("summary", "ReviewBot · " + phase);
        output.put("text", marker);
        if ("POSTED".equals(job.status()) && job.comments() != null && job.draftId() != null
                && decisions.findByDraftIdAndFencingToken(job.draftId(), job.revision())
                        .filter(decision -> decision.getAction() == DecisionAction.APPROVE && !"review-bot:auto-low".equals(decision.getActor())).isPresent()) {
            output.put("annotations", List.of(Jsons.read(job.comments(), ReviewComment[].class)).stream().limit(50)
                    .map(comment -> Map.of("path", comment.path(), "start_line", comment.line(), "end_line", comment.line(),
                            "annotation_level", "notice", "message", comment.body())).toList());
        }
        payload.put("output", output);
        return client.writeCheck(job.repo(), id, payload);
    }

    private static String phase(CheckJob job) {
        if ("POST_FAILED".equals(job.draftStatus())) return "Posting failed";
        return switch (job.status()) {
            case "PLANNING" -> "Queued";
            case "PENDING_APPROVAL" -> "Awaiting approval";
            case "APPROVED" -> "Publishing review";
            case "POSTED" -> "Completed";
            case "DISMISSED" -> "Dismissed";
            case "SUPERSEDED" -> "Superseded";
            case "FAILED" -> "Review failed";
            default -> "Reviewing";
        };
    }

    private record CheckJob(UUID runId, Long githubId, String status, String head, String repo, UUID draftId,
                            String draftStatus, long revision, String comments, String desired) {}
}
