package com.reviewbot.common.event;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record PlanCreatedEvent(
        UUID eventId,
        UUID runId,
        String repo,
        long prNumber,
        String headSha,
        List<String> agents,
        String reasoning,
        Instant occurredAt
) {
}
