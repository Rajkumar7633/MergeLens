package com.reviewbot.common.idempotency;

import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class IdempotencyService {
    private final EntityManager entityManager;

    public IdempotencyService(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    @Transactional
    public boolean claim(String consumer, String messageId) {
        int inserted = entityManager.createNativeQuery("""
                        INSERT INTO processed_messages (consumer, message_id, processed_at)
                        VALUES (:consumer, :messageId, now())
                        ON CONFLICT DO NOTHING
                        """)
                .setParameter("consumer", consumer)
                .setParameter("messageId", messageId)
                .executeUpdate();
        return inserted == 1;
    }

    @Transactional
    public boolean claimWebhook(String deliveryId, String repo, Long prNumber, String headSha, String action) {
        int inserted = entityManager.createNativeQuery("""
                        INSERT INTO webhook_receipts (delivery_id, repo, pr_number, head_sha, action, created_at)
                        VALUES (:deliveryId, :repo, :prNumber, :headSha, :action, now())
                        ON CONFLICT DO NOTHING
                        """)
                .setParameter("deliveryId", deliveryId)
                .setParameter("repo", repo)
                .setParameter("prNumber", prNumber)
                .setParameter("headSha", headSha)
                .setParameter("action", action)
                .executeUpdate();
        return inserted == 1;
    }
}
