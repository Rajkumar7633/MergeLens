package com.reviewbot.common.event;

import java.time.Instant;
import java.util.UUID;

public record ReviewDecisionEvent(
        UUID eventId,
        UUID decisionId,
        UUID draftId,
        UUID runId,
        String action,
        long fencingToken,
        String actor,
        Instant occurredAt
) {
}
