package com.reviewbot.agent;

import java.util.List;

public record FindingDraft(
        String file,
        Integer lineStart,
        Integer lineEnd,
        String severity,
        String category,
        String message,
        double confidence,
        List<EvidenceDraft> evidence
) {
    public boolean hasEvidence() {
        return evidence != null && evidence.stream().anyMatch(item -> item.snippet() != null && !item.snippet().isBlank());
    }
}
