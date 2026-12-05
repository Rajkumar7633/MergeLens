package com.reviewbot.common.event;

import java.time.Instant;
import java.util.UUID;

public record AgentResultEvent(
        UUID eventId,
        UUID runId,
        UUID taskId,
        String agent,
        String status,
        int tokens,
        boolean reducedConfidence,
        Instant occurredAt
) {
}
