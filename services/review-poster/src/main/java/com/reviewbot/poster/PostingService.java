package com.reviewbot.poster;

import com.reviewbot.common.event.ReviewDecisionEvent;
import com.reviewbot.common.json.Jsons;
import com.reviewbot.common.kafka.KafkaTopics;
import com.reviewbot.common.model.DecisionAction;
import com.reviewbot.common.model.DraftStatus;
import com.reviewbot.common.model.Recommendation;
import com.reviewbot.common.model.RunStatus;
import com.reviewbot.common.persistence.DecisionRepository;
import com.reviewbot.common.persistence.PullRequestRepository;
import com.reviewbot.common.persistence.ReviewDraftEntity;
import com.reviewbot.common.persistence.ReviewDraftRepository;
import com.reviewbot.common.persistence.ReviewRunRepository;
import com.reviewbot.github.GithubClient;
import com.reviewbot.github.GithubException;
import com.reviewbot.github.GithubRateLimitException;
import com.reviewbot.github.ReviewComment;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.data.domain.PageRequest;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestClientResponseException;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

@Service
public class PostingService {
    private static final Logger log = LoggerFactory.getLogger(PostingService.class);
    private static final Duration LEASE = Duration.ofMinutes(2);
    private static final int MAX_ATTEMPTS = 8;

    private final TransactionTemplate tx;
    private final ReviewDraftRepository drafts;
    private final DecisionRepository decisions;
    private final ReviewRunRepository runs;
    private final PullRequestRepository pullRequests;
    private final GithubClient github;

    public PostingService(PlatformTransactionManager manager, ReviewDraftRepository drafts, DecisionRepository decisions,
                          ReviewRunRepository runs, PullRequestRepository pullRequests, GithubClient github) {
        this.tx = new TransactionTemplate(manager);
        this.drafts = drafts;
        this.decisions = decisions;
        this.runs = runs;
        this.pullRequests = pullRequests;
        this.github = github;
    }

    @KafkaListener(topics = KafkaTopics.REVIEW_DECISIONS, groupId = "review-poster")
    public void onDecision(String payload) {
        ReviewDecisionEvent event = Jsons.read(payload, ReviewDecisionEvent.class);
        if (!DecisionAction.DISMISS.name().equals(event.action())) {
            post(event.draftId());
        }
    }

    @Scheduled(fixedDelayString = "${reviewbot.posting.poll-ms:1000}")
    public void recoverDuePosts() {
        for (UUID draftId : drafts.findDuePosts(Instant.now(), PageRequest.of(0, 20))) {
            try {
                post(draftId);
            } catch (RuntimeException ex) {
                log.error("could not process posting job for draft {}", draftId, ex);
            }
        }
    }

    private void post(UUID draftId) {
        ReviewDraftEntity claim = tx.execute(status -> claim(draftId));
        if (claim == null) {
            return;
        }
        MDC.put("runId", claim.getRunId().toString());
        try {
            var run = runs.findById(claim.getRunId()).orElseThrow();
            var pr = pullRequests.findById(run.getPrId()).orElseThrow();
            Long reviewId = claim.getGithubReviewId();
            if (reviewId == null && claim.getPostingMarker() != null) {
                var recovered = github.findReview(pr.getRepo(), pr.getPrNumber(), run.getHeadSha(), marker(claim.getPostingMarker()));
                if (recovered.isEmpty()) {
                    defer(claim, "GitHub has not confirmed the review submission.", false);
                    return;
                }
                reviewId = recovered.getAsLong();
                log.info("recovered GitHub review {} for draft {}", reviewId, draftId);
            } else if (reviewId == null) {
                DecisionAction action = decisions.findByDraftIdAndFencingToken(draftId, claim.getFencingToken())
                        .map(decision -> decision.getAction()).orElse(null);
                if (action == null || action == DecisionAction.DISMISS) {
                    defer(claim, "The matching approval decision is missing.", true);
                    return;
                }
                List<ReviewComment> comments = claim.getInlineComments() == null || action == DecisionAction.EDIT
                        ? List.of() : List.of(Jsons.read(claim.getInlineComments(), ReviewComment[].class));
                String remoteHead = github.getHeadSha(pr.getRepo(), pr.getPrNumber());
                UUID submission = beginSubmission(claim, run.getPrId(), run.getHeadSha(), remoteHead);
                if (submission == null) {
                    return;
                }
                // Persist the marker before POST. An interruption from here requires reconciliation.
                try {
                    reviewId = github.createReview(pr.getRepo(), pr.getPrNumber(), run.getHeadSha(),
                            claim.getBody() + "\n\n" + marker(submission), comments);
                } catch (GithubRateLimitException ex) {
                    // GitHub explicitly rejected the request, so it is safe to allow a fresh submission.
                    updateClaim(claim, draft -> draft.setPostingMarker(null));
                    throw ex;
                }
            }

            long confirmedId = reviewId;
            if (!updateClaim(claim, draft -> {
                draft.setGithubReviewId(confirmedId);
                draft.setPostingLeaseUntil(Instant.now().plus(LEASE));
                draft.setPostError(null);
            })) {
                return;
            }
            github.createStatus(pr.getRepo(), run.getHeadSha(), status(claim.getRecommendation()), claim.getSummary(), "review-bot");
            updateClaim(claim, draft -> {
                draft.setStatus(DraftStatus.POSTED);
                clearLease(draft);
                draft.setPostingNextAttemptAt(null);
                var current = runs.findById(run.getId()).orElseThrow();
                current.setStatus(RunStatus.POSTED);
                current.setUpdatedAt(Instant.now());
            });
        } catch (RuntimeException ex) {
            int code = githubStatus(ex);
            String message = code == 0 ? "Posting was interrupted." : "GitHub returned HTTP " + code + ".";
            defer(claim, message, code >= 400 && code < 500 && code != 408 && code != 429);
            log.warn("posting attempt {} for draft {} failed", claim.getPostingAttempts(), draftId, ex);
        } finally {
            MDC.remove("runId");
        }
    }

    private ReviewDraftEntity claim(UUID draftId) {
        ReviewDraftEntity current = drafts.findForDecision(draftId).orElse(null);
        Instant now = Instant.now();
        if (current == null || current.getStatus() != DraftStatus.APPROVED
                || (current.getPostingLeaseUntil() != null && current.getPostingLeaseUntil().isAfter(now))
                || (current.getPostingNextAttemptAt() != null && current.getPostingNextAttemptAt().isAfter(now))) {
            return null;
        }
        current.setPostingOwner(UUID.randomUUID().toString());
        current.setPostingLeaseUntil(now.plus(LEASE));
        current.setPostingAttempts(current.getPostingAttempts() + 1);
        current.setUpdatedAt(now);
        return current;
    }

    private UUID beginSubmission(ReviewDraftEntity claim, UUID prId, String reviewedHead, String remoteHead) {
        return tx.execute(status -> {
            var pr = pullRequests.findForUpdate(prId).orElseThrow();
            ReviewDraftEntity draft = ownedDraft(claim);
            if (draft == null) {
                return null;
            }
            Instant now = Instant.now();
            draft.setUpdatedAt(now);
            if (!reviewedHead.equals(pr.getHeadSha()) || !reviewedHead.equals(remoteHead)) {
                draft.setStatus(DraftStatus.SUPERSEDED);
                draft.setPostError(null);
                draft.setPostingNextAttemptAt(null);
                clearLease(draft);
                var run = runs.findById(claim.getRunId()).orElseThrow();
                run.setStatus(RunStatus.SUPERSEDED);
                run.setUpdatedAt(now);
                return null;
            }
            UUID submission = UUID.randomUUID();
            draft.setPostingMarker(submission);
            draft.setPostingLeaseUntil(now.plus(LEASE));
            return submission;
        });
    }

    private void defer(ReviewDraftEntity claim, String message, boolean permanent) {
        updateClaim(claim, draft -> {
            clearLease(draft);
            boolean exhausted = draft.getPostingAttempts() >= MAX_ATTEMPTS;
            if (permanent || exhausted) {
                draft.setStatus(DraftStatus.POST_FAILED);
                draft.setPostingNextAttemptAt(null);
                if (draft.getPostingMarker() != null && draft.getGithubReviewId() == null) {
                    draft.setPostError(message + " Check GitHub for the original review before reposting.");
                    return;
                }
            } else {
                long seconds = Math.min(60, 2L << Math.min(5, draft.getPostingAttempts() - 1));
                draft.setPostingNextAttemptAt(Instant.now().plusSeconds(seconds));
            }
            draft.setPostError(message);
        });
    }

    private boolean updateClaim(ReviewDraftEntity claim, Consumer<ReviewDraftEntity> mutation) {
        return Boolean.TRUE.equals(tx.execute(status -> {
            ReviewDraftEntity current = ownedDraft(claim);
            if (current == null) {
                return false;
            }
            mutation.accept(current);
            current.setUpdatedAt(Instant.now());
            return true;
        }));
    }

    private ReviewDraftEntity ownedDraft(ReviewDraftEntity claim) {
        return drafts.findForDecision(claim.getId())
                .filter(current -> current.getStatus() == DraftStatus.APPROVED
                        && current.getFencingToken() == claim.getFencingToken()
                        && claim.getPostingOwner().equals(current.getPostingOwner())
                        && current.getPostingLeaseUntil() != null && current.getPostingLeaseUntil().isAfter(Instant.now()))
                .orElse(null);
    }

    private static void clearLease(ReviewDraftEntity draft) {
        draft.setPostingOwner(null);
        draft.setPostingLeaseUntil(null);
    }

    private static String marker(UUID submission) {
        return "<!-- reviewbot-post:" + submission + " -->";
    }

    private static int githubStatus(RuntimeException ex) {
        return switch (ex) {
            case GithubException githubError -> githubError.status();
            case RestClientResponseException responseError -> responseError.getStatusCode().value();
            default -> 0;
        };
    }

    private static String status(Recommendation recommendation) {
        return switch (recommendation) {
            case FAIL -> "failure";
            case WARN -> "pending";
            case PASS -> "success";
        };
    }
}
