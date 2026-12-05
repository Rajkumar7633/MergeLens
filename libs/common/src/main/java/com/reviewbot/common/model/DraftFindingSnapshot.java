package com.reviewbot.common.model;

import java.util.List;

public record DraftFindingSnapshot(List<ReviewFinding> findings, List<String> unfinished, boolean reducedConfidence) {
}
