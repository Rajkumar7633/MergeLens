package com.reviewbot.common.event;

public record TaskPayload(
        String repo,
        long prNumber,
        String headSha,
        String path,
        String patch,
        String kind,
        String findingId
) {
}
