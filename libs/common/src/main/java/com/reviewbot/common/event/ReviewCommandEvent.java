package com.reviewbot.common.event;

import java.time.Instant;
import java.util.UUID;

public record ReviewCommandEvent(
        UUID eventId,
        String deliveryId,
        String repo,
        long prNumber,
        String commentId,
        String body,
        String author,
        Instant occurredAt
) {
}
