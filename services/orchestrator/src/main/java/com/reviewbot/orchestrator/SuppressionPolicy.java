package com.reviewbot.orchestrator;

import com.reviewbot.common.model.Severity;
import com.reviewbot.common.persistence.AgentStatEntity;
import com.reviewbot.common.persistence.FindingEntity;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Decides which findings stay out of the draft. CRITICAL findings are only hidden by an explicit
 * disabledCategories or ignorePaths rule, never by a confidence threshold, so repeated dismissals
 * cannot silence a critical class of bug.
 */
public final class SuppressionPolicy {
    static final int MIN_SAMPLES = 5;
    static final double LOW_ACCEPT_RATE = 0.3;
    static final double LEARNED_THRESHOLD = 0.85;

    private final ReviewRules rules;
    private final Map<String, Double> learned;

    public SuppressionPolicy(ReviewRules rules, Map<String, Double> learned) {
        this.rules = rules == null ? ReviewRules.defaults() : rules;
        this.learned = learned == null ? Map.of() : Map.copyOf(learned);
    }

    public static SuppressionPolicy none() {
        return new SuppressionPolicy(ReviewRules.defaults(), Map.of());
    }

    public static Map<String, Double> learnedFrom(List<AgentStatEntity> stats) {
        Map<String, Double> thresholds = new HashMap<>();
        for (AgentStatEntity stat : stats) {
            long total = stat.getAccepted() + stat.getDismissed();
            if (total < MIN_SAMPLES) {
                continue;
            }
            double acceptRate = stat.getAccepted() / (double) total;
            if (acceptRate < LOW_ACCEPT_RATE) {
                thresholds.put(key(stat.getAgent(), stat.getCategory()), LEARNED_THRESHOLD);
            }
        }
        return thresholds;
    }

    public ReviewRules rules() {
        return rules;
    }

    public Optional<String> hiddenBecause(FindingEntity finding) {
        String category = finding.getCategory() == null ? "" : finding.getCategory().toLowerCase(Locale.ROOT);
        if (rules.disabledCategories().contains(category)) {
            return Optional.of("category disabled by repository rules");
        }
        if (rules.ignores(finding.getFile())) {
            return Optional.of("path ignored by repository rules");
        }
        if (finding.getSeverity() == Severity.CRITICAL) {
            return Optional.empty();
        }
        if (rules.minConfidence() != null) {
            if (finding.getConfidence() < rules.minConfidence()) {
                return Optional.of("confidence below repository minimum " + rules.minConfidence());
            }
            return Optional.empty();
        }
        Double threshold = learned.get(key(finding.getAgent(), finding.getCategory()));
        if (threshold != null && finding.getConfidence() < threshold) {
            return Optional.of("reviewers usually dismiss this category, learned threshold " + threshold);
        }
        return Optional.empty();
    }

    static String key(String agent, String category) {
        return (agent == null ? "" : agent) + ":" + (category == null ? "" : category.toLowerCase(Locale.ROOT));
    }
}
