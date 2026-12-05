package com.reviewbot.common.model;

import java.util.List;
import java.util.UUID;

public record ReviewFinding(UUID id, Severity severity, String category, String path, Integer line,
                            String message, List<String> evidence) {
    public ReviewFinding withMessage(String editedMessage) {
        return new ReviewFinding(id, severity, category, path, line, editedMessage, evidence);
    }
}
