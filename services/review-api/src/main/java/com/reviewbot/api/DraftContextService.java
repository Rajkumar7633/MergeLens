package com.reviewbot.api;

import com.reviewbot.common.event.TaskPayload;
import com.reviewbot.common.hash.Fingerprint;
import com.reviewbot.common.json.Jsons;
import com.reviewbot.common.model.ReviewFinding;
import com.reviewbot.common.model.TaskStatus;
import com.reviewbot.common.persistence.AgentTaskRepository;
import com.reviewbot.common.persistence.ReviewDraftRepository;
import com.reviewbot.common.persistence.ReviewRunRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
class DraftContextService {
    private final ReviewDraftRepository drafts;
    private final ReviewRunRepository runs;
    private final AgentTaskRepository tasks;

    DraftContextService(ReviewDraftRepository drafts, ReviewRunRepository runs, AgentTaskRepository tasks) {
        this.drafts = drafts;
        this.runs = runs;
        this.tasks = tasks;
    }

    public Context get(UUID draftId) {
        var draft = drafts.findById(draftId).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        var run = runs.findById(draft.getRunId()).orElseThrow();
        String patch = runs.findReviewPatch(run.getId()).orElse(null);
        var earlier = drafts.findEarlierSnapshots(run.getPrId(), run.getStartedAt(), PageRequest.of(0, 1));
        Changes changes = null;
        if (!earlier.isEmpty() && draft.getFindingSnapshot() != null) {
            var previous = earlier.getFirst();
            String head = runs.findById(previous.getRunId()).orElseThrow().getHeadSha();
            changes = compare(head, FindingSelection.options(previous), FindingSelection.options(draft));
        }
        var retryable = tasks.findByRunId(run.getId()).stream()
                .filter(task -> task.getStatus() == TaskStatus.FAILED || task.getStatus() == TaskStatus.TIMED_OUT)
                .filter(task -> !"why".equals(Jsons.read(task.getPayload(), TaskPayload.class).kind()))
                .map(task -> task.getAgent()).distinct().sorted().toList();
        return new Context(patch, changes, retryable);
    }

    static Changes compare(String previousHead, List<ReviewFinding> previous, List<ReviewFinding> current) {
        Map<String, ArrayDeque<ReviewFinding>> remaining = new LinkedHashMap<>();
        for (ReviewFinding finding : previous) {
            remaining.computeIfAbsent(fingerprint(finding), ignored -> new ArrayDeque<>()).add(finding);
        }
        List<UUID> added = new ArrayList<>();
        List<UUID> open = new ArrayList<>();
        for (ReviewFinding finding : current) {
            var matches = remaining.get(fingerprint(finding));
            if (matches == null || matches.isEmpty()) {
                added.add(finding.id());
            } else {
                matches.remove();
                open.add(finding.id());
            }
        }
        return new Changes(previousHead, added, open, remaining.values().stream().flatMap(ArrayDeque::stream).toList());
    }

    private static String fingerprint(ReviewFinding finding) {
        return Fingerprint.of(finding.path(), finding.category(), finding.message());
    }

    record Context(String patch, Changes changes, List<String> retryableAgents) {
    }

    record Changes(String previousHead, List<UUID> added, List<UUID> open, List<ReviewFinding> resolved) {
    }
}
