package com.reviewbot.common.persistence;

import com.reviewbot.common.model.DraftStatus;
import com.reviewbot.common.model.Recommendation;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "review_drafts")
public class ReviewDraftEntity {
    @Id
    private UUID id;
    @Column(name = "run_id", nullable = false, unique = true)
    private UUID runId;
    @Column(nullable = false)
    private String summary;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Recommendation recommendation;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private DraftStatus status;
    @Column(nullable = false)
    private String body;
    @com.fasterxml.jackson.annotation.JsonIgnore
    @Column(name = "inline_comments")
    private String inlineComments;
    @com.fasterxml.jackson.annotation.JsonIgnore
    @Column(name = "finding_snapshot")
    private String findingSnapshot;
    @Column(name = "fencing_token", nullable = false)
    private long fencingToken;
    @Column(name = "github_review_id")
    private Long githubReviewId;
    @Column(name = "posting_owner")
    private String postingOwner;
    @com.fasterxml.jackson.annotation.JsonIgnore
    @Column(name = "posting_marker")
    private UUID postingMarker;
    @com.fasterxml.jackson.annotation.JsonIgnore
    @Column(name = "posting_lease_until")
    private Instant postingLeaseUntil;
    @Column(name = "posting_next_attempt_at")
    private Instant postingNextAttemptAt;
    @Column(name = "posting_attempts", nullable = false)
    private int postingAttempts;
    @Column(name = "post_error")
    private String postError;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    public UUID getId() { return id; }
    public void setId(UUID id) { this.id = id; }
    public UUID getRunId() { return runId; }
    public void setRunId(UUID runId) { this.runId = runId; }
    public String getSummary() { return summary; }
    public void setSummary(String summary) { this.summary = summary; }
    public Recommendation getRecommendation() { return recommendation; }
    public void setRecommendation(Recommendation recommendation) { this.recommendation = recommendation; }
    public DraftStatus getStatus() { return status; }
    public void setStatus(DraftStatus status) { this.status = status; }
    public String getBody() { return body; }
    public void setBody(String body) { this.body = body; }
    public String getInlineComments() { return inlineComments; }
    public void setInlineComments(String inlineComments) { this.inlineComments = inlineComments; }
    public String getFindingSnapshot() { return findingSnapshot; }
    public void setFindingSnapshot(String findingSnapshot) { this.findingSnapshot = findingSnapshot; }
    public long getFencingToken() { return fencingToken; }
    public void setFencingToken(long fencingToken) { this.fencingToken = fencingToken; }
    public Long getGithubReviewId() { return githubReviewId; }
    public void setGithubReviewId(Long githubReviewId) { this.githubReviewId = githubReviewId; }
    public String getPostingOwner() { return postingOwner; }
    public void setPostingOwner(String postingOwner) { this.postingOwner = postingOwner; }
    public UUID getPostingMarker() { return postingMarker; }
    public void setPostingMarker(UUID postingMarker) { this.postingMarker = postingMarker; }
    public Instant getPostingLeaseUntil() { return postingLeaseUntil; }
    public void setPostingLeaseUntil(Instant postingLeaseUntil) { this.postingLeaseUntil = postingLeaseUntil; }
    public Instant getPostingNextAttemptAt() { return postingNextAttemptAt; }
    public void setPostingNextAttemptAt(Instant postingNextAttemptAt) { this.postingNextAttemptAt = postingNextAttemptAt; }
    public int getPostingAttempts() { return postingAttempts; }
    public String getPostingPhase() {
        if (status == DraftStatus.POSTED) return "POSTED";
        if (status != DraftStatus.APPROVED && status != DraftStatus.POST_FAILED) return null;
        if (githubReviewId != null) return "COMMIT_STATUS";
        if (postingMarker != null) return "RECONCILIATION";
        return status == DraftStatus.POST_FAILED ? "CHECK_GITHUB" : "REVIEW_SUBMISSION";
    }
    public void setPostingAttempts(int postingAttempts) { this.postingAttempts = postingAttempts; }
    public String getPostError() { return postError; }
    public void setPostError(String postError) { this.postError = postError; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
}
