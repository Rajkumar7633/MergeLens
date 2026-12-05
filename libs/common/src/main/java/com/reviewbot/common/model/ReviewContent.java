package com.reviewbot.common.model;

import java.util.List;

public record ReviewContent(Recommendation recommendation, String summary, String body, List<InlineComment> inlineComments) {
    public static ReviewContent render(List<ReviewFinding> findings, List<String> unfinished, String summarySuffix) {
        long high = findings.stream().filter(finding -> finding.severity().weight() >= Severity.HIGH.weight()).count();
        boolean medium = findings.stream().anyMatch(finding -> finding.severity() == Severity.MEDIUM);
        Recommendation recommendation = high > 0 ? Recommendation.FAIL
                : medium || !unfinished.isEmpty() ? Recommendation.WARN : Recommendation.PASS;
        String summary = "Review recommendation is " + recommendation + ". "
                + findings.size() + " finding(s), " + high + " high or critical.";
        if (!unfinished.isEmpty()) {
            summary += " Agents that did not finish: " + String.join(", ", unfinished) + ".";
        }
        summary += summarySuffix;

        StringBuilder body = new StringBuilder("## Review bot\n\n").append(summary)
                .append("\n\nRecommendation: **").append(recommendation).append("**\n\n");
        if (!unfinished.isEmpty()) {
            body.append("Partial result. Still running or timed out: ").append(String.join(", ", unfinished)).append("\n\n");
        }
        for (ReviewFinding finding : findings) {
            body.append("### ").append(finding.severity()).append(" ").append(finding.category()).append("\n");
            body.append(finding.path());
            if (finding.line() != null) {
                body.append(":").append(finding.line());
            }
            body.append("\n\n").append(finding.message()).append("\n\n");
            for (String snippet : finding.evidence()) {
                body.append("Evidence:\n```\n").append(snippet).append("\n```\n\n");
            }
        }
        if (findings.isEmpty()) {
            body.append("No findings are included in this review.\n");
        }
        List<InlineComment> comments = findings.stream()
                .filter(finding -> finding.line() != null)
                .limit(5)
                .map(finding -> new InlineComment(finding.path(), finding.line(),
                        finding.severity() + " " + finding.category() + ": " + finding.message()))
                .toList();
        return new ReviewContent(recommendation, summary, body.toString(), comments);
    }

    public record InlineComment(String path, int line, String body) {
    }
}
