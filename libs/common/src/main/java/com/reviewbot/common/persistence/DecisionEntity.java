package com.reviewbot.common.persistence;

import com.reviewbot.common.model.DecisionAction;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "decisions")
public class DecisionEntity {
    @Id
    private UUID id;
    @Column(name = "draft_id", nullable = false)
    private UUID draftId;
    @Column(name = "run_id", nullable = false)
    private UUID runId;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private DecisionAction action;
    private String reason;
    @Column(name = "edited_body")
    private String editedBody;
    @Column(name = "finding_feedback")
    private String findingFeedback;
    @Column(nullable = false)
    private String actor;
    @Column(name = "fencing_token", nullable = false)
    private long fencingToken;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    public UUID getId() { return id; }
    public void setId(UUID id) { this.id = id; }
    public UUID getDraftId() { return draftId; }
    public void setDraftId(UUID draftId) { this.draftId = draftId; }
    public UUID getRunId() { return runId; }
    public void setRunId(UUID runId) { this.runId = runId; }
    public DecisionAction getAction() { return action; }
    public void setAction(DecisionAction action) { this.action = action; }
    public String getReason() { return reason; }
    public void setReason(String reason) { this.reason = reason; }
    public String getEditedBody() { return editedBody; }
    public void setEditedBody(String editedBody) { this.editedBody = editedBody; }
    public String getFindingFeedback() { return findingFeedback; }
    public void setFindingFeedback(String findingFeedback) { this.findingFeedback = findingFeedback; }
    public String getActor() { return actor; }
    public void setActor(String actor) { this.actor = actor; }
    public long getFencingToken() { return fencingToken; }
    public void setFencingToken(long fencingToken) { this.fencingToken = fencingToken; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
}
