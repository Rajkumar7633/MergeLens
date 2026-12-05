package com.reviewbot.common.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

@Entity
@Table(name = "webhook_receipts")
public class WebhookReceiptEntity {
    @Id
    @Column(name = "delivery_id")
    private String deliveryId;
    private String repo;
    @Column(name = "pr_number")
    private Long prNumber;
    @Column(name = "head_sha")
    private String headSha;
    private String action;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    public String getDeliveryId() { return deliveryId; }
    public void setDeliveryId(String deliveryId) { this.deliveryId = deliveryId; }
    public String getRepo() { return repo; }
    public void setRepo(String repo) { this.repo = repo; }
    public Long getPrNumber() { return prNumber; }
    public void setPrNumber(Long prNumber) { this.prNumber = prNumber; }
    public String getHeadSha() { return headSha; }
    public void setHeadSha(String headSha) { this.headSha = headSha; }
    public String getAction() { return action; }
    public void setAction(String action) { this.action = action; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
}
