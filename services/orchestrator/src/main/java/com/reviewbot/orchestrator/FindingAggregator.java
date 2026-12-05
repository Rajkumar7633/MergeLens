package com.reviewbot.orchestrator;

import com.reviewbot.common.model.Recommendation;
import com.reviewbot.common.model.ReviewContent;
import com.reviewbot.common.model.ReviewFinding;
import com.reviewbot.common.model.VerificationStatus;
import com.reviewbot.common.persistence.FindingEntity;
import com.reviewbot.common.persistence.FindingEvidenceEntity;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

public final class FindingAggregator {
    public Aggregated aggregate(List<FindingEntity> findings, List<FindingEvidenceEntity> evidence, List<String> unfinished) {
        return aggregate(findings, evidence, unfinished, SuppressionPolicy.none());
    }

    public Aggregated aggregate(List<FindingEntity> findings, List<FindingEvidenceEntity> evidence, List<String> unfinished,
                                SuppressionPolicy policy) {
        Map<UUID, List<FindingEvidenceEntity>> byFinding = evidence.stream()
                .collect(Collectors.groupingBy(FindingEvidenceEntity::getFindingId));
        List<Hidden> hidden = new ArrayList<>();
        List<FindingEntity> ranked = new ArrayList<>();
        for (FindingEntity finding : findings) {
            if (finding.getVerification() == VerificationStatus.REJECTED) {
                continue;
            }
            Optional<String> reason = policy.hiddenBecause(finding);
            if (reason.isPresent()) {
                hidden.add(new Hidden(finding, reason.get()));
            } else {
                ranked.add(finding);
            }
        }
        ranked.sort(Comparator.comparingDouble(this::score).reversed());
        List<FindingEntity> merged = new ArrayList<>();
        for (FindingEntity finding : ranked) {
            boolean overlaps = merged.stream().anyMatch(existing -> overlaps(existing, finding));
            if (!overlaps) {
                merged.add(finding);
            }
        }
        List<ReviewFinding> snapshot = merged.stream()
                .map(finding -> new ReviewFinding(finding.getId(), finding.getSeverity(), finding.getCategory(),
                        finding.getFile(), finding.getLineStart(), finding.getMessage(),
                        byFinding.getOrDefault(finding.getId(), List.of()).stream().map(FindingEvidenceEntity::getSnippet).toList()))
                .toList();
        String note = hidden.isEmpty() ? "" : " " + hidden.size() + " hidden by repository rules or learned thresholds.";
        ReviewContent content = ReviewContent.render(snapshot, unfinished == null ? List.of() : unfinished, note);
        StringBuilder body = new StringBuilder(content.body());
        if (!hidden.isEmpty()) {
            body.append("\n<details><summary>Hidden findings (").append(hidden.size()).append(")</summary>\n\n");
            for (Hidden item : hidden) {
                body.append("- ").append(item.finding().getSeverity()).append(" ").append(item.finding().getCategory())
                        .append(" in ").append(item.finding().getFile()).append(": ").append(item.reason()).append("\n");
            }
            body.append("\n</details>\n");
        }
        return new Aggregated(content.recommendation(), content.summary(), body.toString(), merged, List.copyOf(hidden),
                snapshot, content.inlineComments());
    }

    private boolean overlaps(FindingEntity left, FindingEntity right) {
        if (!left.getFile().equals(right.getFile()) || !left.getCategory().equals(right.getCategory())) {
            return false;
        }
        int leftStart = left.getLineStart() == null ? 0 : left.getLineStart();
        int leftEnd = left.getLineEnd() == null ? leftStart : left.getLineEnd();
        int rightStart = right.getLineStart() == null ? 0 : right.getLineStart();
        int rightEnd = right.getLineEnd() == null ? rightStart : right.getLineEnd();
        return leftStart <= rightEnd + 2 && rightStart <= leftEnd + 2;
    }

    private double score(FindingEntity finding) {
        double confidence = finding.getVerification() == VerificationStatus.DOWNGRADED
                ? finding.getConfidence() * 0.5
                : finding.getConfidence();
        return finding.getSeverity().weight() * confidence;
    }

    public record Hidden(FindingEntity finding, String reason) {
    }

    public record Aggregated(Recommendation recommendation, String summary, String body, List<FindingEntity> findings,
                             List<Hidden> hidden, List<ReviewFinding> snapshot, List<ReviewContent.InlineComment> inlineComments) {
    }
}
