package com.reviewbot.api;

import com.reviewbot.common.model.DecisionAction;
import com.reviewbot.common.model.DraftStatus;
import com.reviewbot.common.model.ReviewContent;
import com.reviewbot.common.persistence.FindingEntity;
import com.reviewbot.common.persistence.FindingEvidenceEntity;
import com.reviewbot.common.persistence.FindingEvidenceRepository;
import com.reviewbot.common.persistence.FindingRepository;
import com.reviewbot.common.persistence.ReviewDraftEntity;
import com.reviewbot.common.persistence.ReviewDraftRepository;
import org.springframework.http.MediaType;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

@RestController
@RequestMapping("/api")
public class DraftController {
    private static final Duration STREAM_LIMIT = Duration.ofMinutes(10);
    private static final Duration POLL = Duration.ofSeconds(1);
    private static final Duration HEARTBEAT = Duration.ofSeconds(15);

    private final ReviewDraftRepository drafts;
    private final FindingRepository findings;
    private final FindingEvidenceRepository evidence;
    private final ApprovalService approvals;
    private final ProgressService progress;
    private final DraftContextService context;
    private final AgentRetryService retry;

    public DraftController(ReviewDraftRepository drafts, FindingRepository findings, FindingEvidenceRepository evidence,
                           ApprovalService approvals, ProgressService progress, DraftContextService context, AgentRetryService retry) {
        this.drafts = drafts;
        this.findings = findings;
        this.evidence = evidence;
        this.approvals = approvals;
        this.progress = progress;
        this.context = context;
        this.retry = retry;
    }

    @GetMapping("/drafts/{id}/context")
    public DraftContextService.Context context(@PathVariable UUID id) {
        return context.get(id);
    }

    @PostMapping("/drafts/{id}/retry/{agent}")
    public ResponseEntity<Map<String, Integer>> retry(@PathVariable UUID id, @PathVariable String agent,
                                                       @RequestBody(required = false) DecisionRequest request) {
        return ResponseEntity.accepted().body(Map.of("tasks", retry.retry(id, agent, request == null ? null : request.revision())));
    }

    @GetMapping("/drafts")
    public List<ReviewDraftEntity> list() {
        return drafts.findAllByOrderByCreatedAtDesc();
    }

    @GetMapping("/drafts/pending")
    public List<ReviewDraftEntity> pending() {
        return drafts.findByStatusOrderByCreatedAtDesc(DraftStatus.PENDING_APPROVAL);
    }

    @GetMapping("/drafts/{id}")
    public Map<String, Object> one(@PathVariable UUID id) {
        ReviewDraftEntity draft = drafts.findById(id).orElseThrow();
        List<FindingEntity> found = findings.findByRunId(draft.getRunId());
        List<FindingEvidenceEntity> proof = evidence.findByFindingIdIn(found.stream().map(FindingEntity::getId).toList());
        return Map.of("draft", draft, "findings", found, "evidence", proof, "findingOptions", FindingSelection.options(draft));
    }

    @PostMapping("/drafts/{id}/preview")
    public ReviewContent preview(@PathVariable UUID id, @RequestBody DecisionRequest request) {
        ReviewDraftEntity draft = drafts.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Draft not found"));
        if (draft.getStatus() != DraftStatus.PENDING_APPROVAL
                || (request.revision() != null && request.revision() != draft.getFencingToken())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Draft already has a decision");
        }
        return FindingSelection.render(draft, request.findings()).content();
    }

    @PostMapping("/drafts/{id}/approve")
    public Map<String, String> approve(@PathVariable UUID id, @RequestBody(required = false) DecisionRequest request,
                                       @RequestAttribute(name = DecisionAuthorization.AUTHENTICATED_REVIEWER, required = false) String reviewer) {
        var decision = approvals.decide(id, DecisionAction.APPROVE, actor(request, reviewer), reason(request), null,
                request == null ? null : request.findings(), request == null ? null : request.revision());
        return Map.of("decisionId", decision.getId().toString());
    }

    @PostMapping("/drafts/{id}/dismiss")
    public Map<String, String> dismiss(@PathVariable UUID id, @RequestBody(required = false) DecisionRequest request,
                                       @RequestAttribute(name = DecisionAuthorization.AUTHENTICATED_REVIEWER, required = false) String reviewer) {
        var decision = approvals.decide(id, DecisionAction.DISMISS, actor(request, reviewer), reason(request), null, null,
                request == null ? null : request.revision());
        return Map.of("decisionId", decision.getId().toString());
    }

    @PostMapping("/drafts/{id}/edit")
    public Map<String, String> edit(@PathVariable UUID id, @RequestBody DecisionRequest request,
                                    @RequestAttribute(name = DecisionAuthorization.AUTHENTICATED_REVIEWER, required = false) String reviewer) {
        var decision = approvals.decide(id, DecisionAction.EDIT, actor(request, reviewer), reason(request), request.body(), null, request.revision());
        return Map.of("decisionId", decision.getId().toString());
    }

    @GetMapping("/runs")
    public List<ProgressService.RunSummary> runs() {
        return progress.recent();
    }

    @GetMapping("/runs/{id}")
    public ResponseEntity<ProgressService.RunProgress> run(@PathVariable UUID id) {
        return ResponseEntity.of(progress.snapshot(id));
    }

    @GetMapping(value = "/runs/{id}/progress", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter progress(@PathVariable UUID id) {
        SseEmitter emitter = new SseEmitter(STREAM_LIMIT.toMillis());
        AtomicBoolean open = new AtomicBoolean(true);
        emitter.onCompletion(() -> open.set(false));
        emitter.onTimeout(() -> open.set(false));
        emitter.onError(error -> open.set(false));
        Thread.ofVirtual().name("progress-" + id).start(() -> stream(id, emitter, open));
        return emitter;
    }

    private void stream(UUID id, SseEmitter emitter, AtomicBoolean open) {
        Object last = null;
        long lastSent = 0;
        try {
            while (open.get()) {
                var snapshot = progress.snapshot(id);
                if (snapshot.isEmpty()) {
                    emitter.send(SseEmitter.event().name("missing").data(Map.of("runId", id.toString())));
                    emitter.complete();
                    return;
                }
                long now = System.currentTimeMillis();
                if (!snapshot.get().equals(last)) {
                    emitter.send(SseEmitter.event().name("progress").data(snapshot.get()));
                    last = snapshot.get();
                    lastSent = now;
                } else if (now - lastSent >= HEARTBEAT.toMillis()) {
                    emitter.send(SseEmitter.event().comment("heartbeat"));
                    lastSent = now;
                }
                if (snapshot.get().finished()) {
                    emitter.complete();
                    return;
                }
                Thread.sleep(POLL.toMillis());
            }
        } catch (IOException | IllegalStateException ex) {
            emitter.completeWithError(ex);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            emitter.complete();
        }
    }

    private static String actor(DecisionRequest request, String reviewer) {
        if (reviewer != null) {
            return reviewer;
        }
        return request == null || request.actor() == null ? "reviewer" : request.actor();
    }

    private static String reason(DecisionRequest request) {
        return request == null ? null : request.reason();
    }

    public record DecisionRequest(String actor, String reason, String body, List<FindingSelection.Choice> findings, Long revision) {
    }
}
