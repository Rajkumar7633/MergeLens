package com.reviewbot.common.event;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record ReviewCompletedEvent(
        UUID eventId,
        UUID runId,
        String status,
        List<String> unfinishedAgents,
        Instant occurredAt
) {
}
