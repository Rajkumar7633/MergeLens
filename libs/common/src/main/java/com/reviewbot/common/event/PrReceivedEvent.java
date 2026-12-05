package com.reviewbot.common.event;

import java.time.Instant;
import java.util.UUID;

public record PrReceivedEvent(
        UUID eventId,
        String deliveryId,
        String repo,
        long prNumber,
        String headSha,
        String baseSha,
        String action,
        String title,
        Long installationId,
        Instant occurredAt,
        String headBranch
) {
    public PrReceivedEvent(UUID eventId, String deliveryId, String repo, long prNumber, String headSha,
                           String baseSha, String action, String title, Long installationId, Instant occurredAt) {
        this(eventId, deliveryId, repo, prNumber, headSha, baseSha, action, title, installationId, occurredAt, null);
    }
}
