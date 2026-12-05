package com.reviewbot.common.event;

import java.time.Instant;
import java.util.UUID;

public record AgentTaskEvent(
        UUID eventId,
        UUID runId,
        UUID taskId,
        String agent,
        String repo,
        long prNumber,
        String headSha,
        int chunkIndex,
        Instant occurredAt
) {
}
