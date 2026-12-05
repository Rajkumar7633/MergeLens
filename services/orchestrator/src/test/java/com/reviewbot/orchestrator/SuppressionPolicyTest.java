package com.reviewbot.orchestrator;

import com.reviewbot.common.model.Recommendation;
import com.reviewbot.common.model.Severity;
import com.reviewbot.common.model.VerificationStatus;
import com.reviewbot.common.persistence.AgentStatEntity;
import com.reviewbot.common.persistence.FindingEntity;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SuppressionPolicyTest {
    @Test
    void adminRulesOverrideTheRepositoryFile() {
        var file = ReviewRules.parseYaml("""
                minConfidence: 0.4
                autoPostLow: true
                ignorePaths: ["**/generated/**"]
                """);
        var admin = ReviewRules.parseJson("{\"autoPostLow\": false, \"disabledCategories\": [\"Naming\"]}");
        ReviewRules rules = ReviewRules.merge(file, admin);
        assertEquals(0.4, rules.minConfidence());
        assertFalse(rules.autoPostLow());
        assertTrue(rules.disabledCategories().contains("naming"));
        assertTrue(rules.ignores("src/generated/Foo.java"));
        assertTrue(rules.ignores("generated/Foo.java"));
        assertFalse(rules.ignores("src/notgenerated/Foo.java"));
        assertEquals(rules, ReviewRules.fromSnapshot(rules.toJson()));
    }

    @Test
    void learnedThresholdNeedsFiveSamplesAndALowAcceptRate() {
        Map<String, Double> learned = SuppressionPolicy.learnedFrom(List.of(
                stat("performance", "unbounded_collection", 1, 6),
                stat("design", "naming", 1, 2),
                stat("security", "sql_injection", 4, 2)));
        assertEquals(Map.of("performance:unbounded_collection", 0.85), learned);
    }

    @Test
    void aggregatorHidesDismissedCategoriesButNeverACriticalOne() {
        Map<String, Double> learned = Map.of(
                "performance:unbounded_collection", 0.85,
                "security:hardcoded_secret", 0.99);
        SuppressionPolicy policy = new SuppressionPolicy(ReviewRules.defaults(), learned);
        FindingEntity noisy = finding("performance", "unbounded_collection", Severity.LOW, 0.62, "A.java", 10);
        FindingEntity secret = finding("security", "hardcoded_secret", Severity.CRITICAL, 0.95, "B.java", 3);
        FindingEntity rejected = finding("design", "layering", Severity.MEDIUM, 0.8, "C.java", 1);
        rejected.setVerification(VerificationStatus.REJECTED);

        FindingAggregator.Aggregated result = new FindingAggregator()
                .aggregate(List.of(noisy, secret, rejected), List.of(), List.of(), policy);

        assertEquals(List.of(secret), result.findings());
        assertEquals(1, result.hidden().size());
        assertEquals(noisy, result.hidden().getFirst().finding());
        assertEquals(Recommendation.FAIL, result.recommendation());
        assertTrue(result.body().contains("Hidden findings (1)"));
        assertTrue(result.summary().contains("1 hidden"));
    }

    @Test
    void repositoryMinimumReplacesLearnedThresholds() {
        ReviewRules rules = ReviewRules.from(ReviewRules.parseYaml("minConfidence: 0.5"));
        SuppressionPolicy policy = new SuppressionPolicy(rules, Map.of("performance:unbounded_collection", 0.85));
        assertTrue(policy.hiddenBecause(finding("performance", "unbounded_collection", Severity.LOW, 0.62, "A.java", 1)).isEmpty());
        assertTrue(policy.hiddenBecause(finding("performance", "missing_index", Severity.MEDIUM, 0.45, "A.java", 1)).isPresent());
    }

    private static AgentStatEntity stat(String agent, String category, long accepted, long dismissed) {
        AgentStatEntity stat = new AgentStatEntity();
        stat.setAgent(agent);
        stat.setCategory(category);
        stat.setAccepted(accepted);
        stat.setDismissed(dismissed);
        return stat;
    }

    static FindingEntity finding(String agent, String category, Severity severity, double confidence, String file, int line) {
        FindingEntity finding = new FindingEntity();
        finding.setId(UUID.randomUUID());
        finding.setAgent(agent);
        finding.setCategory(category);
        finding.setSeverity(severity);
        finding.setConfidence(confidence);
        finding.setFile(file);
        finding.setLineStart(line);
        finding.setLineEnd(line);
        finding.setMessage(category + " in " + file);
        finding.setVerification(VerificationStatus.UNVERIFIED);
        return finding;
    }
}
