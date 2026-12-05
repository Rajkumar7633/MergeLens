package com.reviewbot.api;

import com.reviewbot.common.config.ReviewBotProperties;
import com.reviewbot.common.event.PrReceivedEvent;
import com.reviewbot.common.hash.Fingerprint;
import com.reviewbot.common.kafka.KafkaTopics;
import com.reviewbot.common.model.LocalReview;
import com.reviewbot.common.model.RunStatus;
import com.reviewbot.common.outbox.OutboxWriter;
import com.reviewbot.common.persistence.PullRequestEntity;
import com.reviewbot.common.persistence.PullRequestRepository;
import com.reviewbot.common.persistence.ReviewRunEntity;
import com.reviewbot.common.persistence.ReviewRunRepository;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

@Service
class PatchReviews {
    static final int MAX_BYTES = 512 * 1024;
    private static final Pattern HUNK = Pattern.compile("^@@ -[0-9]+(?:,([0-9]+))? \\+[0-9]+(?:,([0-9]+))? @@.*$");

    private final JdbcTemplate jdbc;
    private final PullRequestRepository requests;
    private final ReviewRunRepository runs;
    private final OutboxWriter outbox;
    private final ReviewBotProperties properties;

    PatchReviews(JdbcTemplate jdbc, PullRequestRepository requests, ReviewRunRepository runs, OutboxWriter outbox,
                 ReviewBotProperties properties) {
        this.jdbc = jdbc;
        this.requests = requests;
        this.runs = runs;
        this.outbox = outbox;
        this.properties = properties;
    }

    @Transactional
    public UUID submit(String input, String title) {
        String patch = normalize(input);
        Instant now = Instant.now();
        UUID runId = UUID.randomUUID();
        UUID prId = UUID.randomUUID();
        long number = -jdbc.queryForObject("SELECT nextval('local_review_numbers')", Long.class);
        String sha = Fingerprint.sha256(patch);

        var request = new PullRequestEntity();
        request.setId(prId);
        request.setRepo(LocalReview.REPOSITORY);
        request.setPrNumber(number);
        request.setHeadSha(sha);
        request.setTitle(title == null || title.isBlank() ? "Uploaded patch" : title.strip().substring(0, Math.min(title.strip().length(), 200)));
        request.setStatus("OPEN");
        request.setCreatedAt(now);
        request.setUpdatedAt(now);
        requests.saveAndFlush(request);

        var run = new ReviewRunEntity();
        run.setId(runId);
        run.setPrId(prId);
        run.setHeadSha(sha);
        run.setStatus(RunStatus.PLANNING);
        run.setStartedAt(now);
        run.setUpdatedAt(now);
        run.setDeadlineAt(now.plusSeconds(properties.getDeadline().getSeconds()));
        runs.saveAndFlush(run);
        runs.saveReviewPatch(runId, patch);
        var event = new PrReceivedEvent(runId, null, LocalReview.REPOSITORY, number, sha, null,
                LocalReview.ACTION, request.getTitle(), null, now);
        outbox.enqueue(KafkaTopics.PR_EVENTS, KafkaTopics.prKey(request.getRepo(), number), event,
                Map.of("event-id", runId.toString()));
        return runId;
    }

    static String normalize(String text) {
        if (text.isBlank() || text.indexOf('\0') >= 0) throw invalid();
        String[] lines = text.replace("\r\n", "\n").split("\n", -1);
        var patch = new StringBuilder();
        boolean gitHeader = false;
        boolean hasHunk = false;
        int oldLines = 0;
        int newLines = 0;
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            if (oldLines > 0 || newLines > 0) {
                if (line.startsWith(" ")) { oldLines--; newLines--; }
                else if (line.startsWith("-")) oldLines--;
                else if (line.startsWith("+")) newLines--;
                else if (!line.startsWith("\\ ")) throw invalid();
                if (oldLines < 0 || newLines < 0) throw invalid();
            } else if (line.startsWith("diff --git ")) {
                gitHeader = true;
            } else if (line.startsWith("--- ") && i + 1 < lines.length && lines[i + 1].startsWith("+++ ")) {
                if (!gitHeader) {
                    String oldPath = path(line);
                    String newPath = path(lines[i + 1]);
                    String left = oldPath.equals("/dev/null") ? newPath : oldPath;
                    String right = newPath.equals("/dev/null") ? oldPath : newPath;
                    if (left.isBlank() || right.isBlank() || right.equals("/dev/null")) throw invalid();
                    patch.append("diff --git a/").append(left).append(" b/").append(right).append('\n');
                    patch.append("--- ").append(oldPath.equals("/dev/null") ? oldPath : "a/" + oldPath).append('\n');
                    patch.append("+++ ").append(newPath.equals("/dev/null") ? newPath : "b/" + newPath).append('\n');
                    i++;
                    continue;
                }
                gitHeader = false;
            } else if (line.startsWith("@@ ")) {
                var hunk = HUNK.matcher(line);
                if (!hunk.matches()) throw invalid();
                oldLines = count(hunk.group(1));
                newLines = count(hunk.group(2));
                hasHunk = true;
            }
            if (i > 0 || !line.isBlank()) patch.append(line).append('\n');
        }
        if (!hasHunk || oldLines != 0 || newLines != 0 || !patch.toString().contains("diff --git ")) throw invalid();
        return patch.toString();
    }

    private static String path(String header) {
        return header.substring(4).split("\t", 2)[0].replaceFirst("^[ab]/", "");
    }

    private static int count(String value) {
        try {
            return value == null ? 1 : Integer.parseInt(value);
        } catch (NumberFormatException ex) {
            throw invalid();
        }
    }

    private static ResponseStatusException invalid() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, "Upload a unified text diff with complete hunks.");
    }
}
