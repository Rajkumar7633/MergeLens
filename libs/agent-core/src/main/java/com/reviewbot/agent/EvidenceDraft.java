package com.reviewbot.agent;

public record EvidenceDraft(String kind, String snippet, String file, Integer lineStart, Integer lineEnd) {
}
