package com.reviewbot.common.event;

import java.time.Instant;
import java.util.UUID;

public record DeadlineFiredEvent(
        UUID eventId,
        UUID runId,
        Instant occurredAt
) {
}
