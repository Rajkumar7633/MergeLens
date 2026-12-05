package com.reviewbot.common.persistence;

import com.reviewbot.common.model.Recommendation;
import com.reviewbot.common.model.RunStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.DynamicUpdate;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.UUID;

@Entity
@DynamicUpdate
@Table(name = "review_runs")
public class ReviewRunEntity {
    @Id
    private UUID id;
    @Column(name = "pr_id", nullable = false)
    private UUID prId;
    @Column(name = "head_sha", nullable = false)
    private String headSha;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private RunStatus status;
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    private String plan;
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    private String rules;
    private String summary;
    @Enumerated(EnumType.STRING)
    private Recommendation recommendation;
    @Column(name = "fencing_token", nullable = false)
    private long fencingToken;
    @Column(name = "trace_id")
    private String traceId;
    @Column(name = "reduced_confidence", nullable = false)
    private boolean reducedConfidence;
    @Column(name = "deadline_at")
    private Instant deadlineAt;
    @Column(name = "deadline_fired", nullable = false)
    private boolean deadlineFired;
    @Column(name = "unfinished_agents")
    private String unfinishedAgents;
    private String error;
    @Column(name = "tokens_used", nullable = false)
    private long tokensUsed;
    @Column(name = "started_at", nullable = false)
    private Instant startedAt;
    @Column(name = "completed_at")
    private Instant completedAt;
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    public UUID getId() { return id; }
    public void setId(UUID id) { this.id = id; }
    public UUID getPrId() { return prId; }
    public void setPrId(UUID prId) { this.prId = prId; }
    public String getHeadSha() { return headSha; }
    public void setHeadSha(String headSha) { this.headSha = headSha; }
    public RunStatus getStatus() { return status; }
    public void setStatus(RunStatus status) { this.status = status; }
    public String getPlan() { return plan; }
    public void setPlan(String plan) { this.plan = plan; }
    public String getRules() { return rules; }
    public void setRules(String rules) { this.rules = rules; }
    public String getSummary() { return summary; }
    public void setSummary(String summary) { this.summary = summary; }
    public Recommendation getRecommendation() { return recommendation; }
    public void setRecommendation(Recommendation recommendation) { this.recommendation = recommendation; }
    public long getFencingToken() { return fencingToken; }
    public void setFencingToken(long fencingToken) { this.fencingToken = fencingToken; }
    public String getTraceId() { return traceId; }
    public void setTraceId(String traceId) { this.traceId = traceId; }
    public boolean isReducedConfidence() { return reducedConfidence; }
    public void setReducedConfidence(boolean reducedConfidence) { this.reducedConfidence = reducedConfidence; }
    public Instant getDeadlineAt() { return deadlineAt; }
    public void setDeadlineAt(Instant deadlineAt) { this.deadlineAt = deadlineAt; }
    public boolean isDeadlineFired() { return deadlineFired; }
    public void setDeadlineFired(boolean deadlineFired) { this.deadlineFired = deadlineFired; }
    public String getUnfinishedAgents() { return unfinishedAgents; }
    public void setUnfinishedAgents(String unfinishedAgents) { this.unfinishedAgents = unfinishedAgents; }
    public String getError() { return error; }
    public void setError(String error) { this.error = error; }
    public long getTokensUsed() { return tokensUsed; }
    public void setTokensUsed(long tokensUsed) { this.tokensUsed = tokensUsed; }
    public Instant getStartedAt() { return startedAt; }
    public void setStartedAt(Instant startedAt) { this.startedAt = startedAt; }
    public Instant getCompletedAt() { return completedAt; }
    public void setCompletedAt(Instant completedAt) { this.completedAt = completedAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
}
