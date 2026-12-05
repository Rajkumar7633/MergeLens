package com.reviewbot.common.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "agent_stats")
public class AgentStatEntity {
    @Id
    private UUID id;
    @Column(nullable = false)
    private String repo;
    @Column(nullable = false)
    private String agent;
    @Column(nullable = false)
    private String category;
    @Column(nullable = false)
    private long accepted;
    @Column(nullable = false)
    private long dismissed;
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    public UUID getId() { return id; }
    public void setId(UUID id) { this.id = id; }
    public String getRepo() { return repo; }
    public void setRepo(String repo) { this.repo = repo; }
    public String getAgent() { return agent; }
    public void setAgent(String agent) { this.agent = agent; }
    public String getCategory() { return category; }
    public void setCategory(String category) { this.category = category; }
    public long getAccepted() { return accepted; }
    public void setAccepted(long accepted) { this.accepted = accepted; }
    public long getDismissed() { return dismissed; }
    public void setDismissed(long dismissed) { this.dismissed = dismissed; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
}
