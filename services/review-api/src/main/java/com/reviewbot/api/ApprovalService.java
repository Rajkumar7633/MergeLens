package com.reviewbot.api;

import com.reviewbot.common.event.ReviewDecisionEvent;
import com.reviewbot.common.json.Jsons;
import com.reviewbot.common.kafka.KafkaTopics;
import com.reviewbot.common.model.DecisionAction;
import com.reviewbot.common.model.DraftStatus;
import com.reviewbot.common.model.LocalReview;
import com.reviewbot.common.model.RunStatus;
import com.reviewbot.common.outbox.OutboxWriter;
import com.reviewbot.common.persistence.DecisionEntity;
import com.reviewbot.common.persistence.DecisionRepository;
import com.reviewbot.common.persistence.PullRequestRepository;
import com.reviewbot.common.persistence.ReviewDraftEntity;
import com.reviewbot.common.persistence.ReviewDraftRepository;
import com.reviewbot.common.persistence.ReviewRunEntity;
import com.reviewbot.common.persistence.ReviewRunRepository;
import org.springframework.stereotype.Service;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class ApprovalService {
    private final ReviewDraftRepository drafts;
    private final ReviewRunRepository runs;
    private final PullRequestRepository pullRequests;
    private final DecisionRepository decisions;
    private final OutboxWriter outbox;

    public ApprovalService(ReviewDraftRepository drafts, ReviewRunRepository runs, PullRequestRepository pullRequests,
                           DecisionRepository decisions, OutboxWriter outbox) {
        this.drafts = drafts;
        this.runs = runs;
        this.pullRequests = pullRequests;
        this.decisions = decisions;
        this.outbox = outbox;
    }

    @Transactional
    public DecisionEntity decide(UUID draftId, DecisionAction action, String actor, String reason, String editedBody,
                                 List<FindingSelection.Choice> findings, Long revision) {
        var pullRequest = pullRequests.findForDraftUpdate(draftId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Draft not found"));
        ReviewDraftEntity draft = drafts.findForDecision(draftId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Draft not found"));
        ReviewRunEntity run = runs.findById(draft.getRunId()).orElseThrow();
        if (draft.getStatus() == DraftStatus.SUPERSEDED
                || (draft.getStatus() == DraftStatus.PENDING_APPROVAL && !run.getHeadSha().equals(pullRequest.getHeadSha()))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "A newer commit superseded this draft");
        }
        if (draft.getStatus() != DraftStatus.PENDING_APPROVAL || (revision != null && revision != draft.getFencingToken())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Draft already has a decision");
        }
        if (action == DecisionAction.EDIT && (editedBody == null || editedBody.isBlank())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Edited review body is required");
        }
        var selected = findings == null ? null : FindingSelection.render(draft, findings);
        if (selected != null) {
            var content = selected.content();
            draft.setBody(content.body());
            draft.setSummary(content.summary());
            draft.setRecommendation(content.recommendation());
            draft.setInlineComments(Jsons.write(content.inlineComments()));
            run.setSummary(content.summary());
            run.setRecommendation(content.recommendation());
        }
        long token = run.getFencingToken() + 1;
        run.setFencingToken(token);
        run.setUpdatedAt(Instant.now());
        draft.setFencingToken(token);
        draft.setUpdatedAt(Instant.now());
        if (editedBody != null && !editedBody.isBlank()) {
            draft.setBody(editedBody);
        }
        if (action == DecisionAction.DISMISS) {
            draft.setStatus(DraftStatus.DISMISSED);
            run.setStatus(RunStatus.DISMISSED);
        } else if (LocalReview.isLocal(pullRequest.getPrNumber())) {
            draft.setStatus(DraftStatus.FINALIZED);
            run.setStatus(RunStatus.FINALIZED);
        } else {
            draft.setStatus(DraftStatus.APPROVED);
            run.setStatus(RunStatus.APPROVED);
        }
        DecisionEntity decision = new DecisionEntity();
        decision.setId(UUID.randomUUID());
        decision.setDraftId(draft.getId());
        decision.setRunId(run.getId());
        decision.setAction(action);
        decision.setReason(reason);
        decision.setEditedBody(draft.getBody());
        if (selected != null) {
            decision.setFindingFeedback(Jsons.write(selected.feedback()));
        }
        decision.setActor(actor == null || actor.isBlank() ? "reviewer" : actor);
        decision.setFencingToken(token);
        decision.setCreatedAt(Instant.now());
        decisions.save(decision);
        outbox.enqueue(KafkaTopics.REVIEW_DECISIONS, run.getId().toString(),
                new ReviewDecisionEvent(decision.getId(), decision.getId(), draft.getId(), run.getId(),
                        action.name(), token, decision.getActor(), decision.getCreatedAt()),
                Map.of("event-id", decision.getId().toString()));
        return decision;
    }
}
