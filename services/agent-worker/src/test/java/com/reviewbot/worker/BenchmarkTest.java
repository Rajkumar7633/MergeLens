package com.reviewbot.worker;

import com.reviewbot.agent.DiffAnalyzer;
import com.reviewbot.agent.FindingDraft;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Regression gate for the heuristic specialists. The floors below are set just under the scores
 * measured when they were last raised; lower them only with a reason in the commit message.
 */
class BenchmarkTest {
    static final double MIN_RECALL = 1.0;
    static final double MIN_PRECISION = 1.0;
    static final double MAX_CLEAN_FALSE_POSITIVE_RATE = 0.0;

    private final List<DiffAnalyzer> analyzers = List.of(
            new SecurityAnalyzer(), new PerformanceAnalyzer(), new DesignAnalyzer(), new TestAnalyzer());

    @Test
    void specialistsMeetTheRecallAndFalsePositiveFloors() throws IOException {
        List<Map<String, Object>> cases = loadCases();
        int truePositives = 0;
        int falseNegatives = 0;
        int falsePositives = 0;
        int cleanCases = 0;
        int cleanCasesFlagged = 0;
        List<String> rows = new ArrayList<>();
        for (Map<String, Object> item : cases) {
            String id = (String) item.get("id");
            Set<String> expected = new TreeSet<>(asStrings(item.get("expected")));
            Set<String> raised = new TreeSet<>();
            for (DiffAnalyzer analyzer : analyzers) {
                for (FindingDraft finding : analyzer.analyze((String) item.get("diff"))) {
                    raised.add(finding.category().toLowerCase(Locale.ROOT));
                }
            }
            Set<String> missed = new TreeSet<>(expected);
            missed.removeAll(raised);
            Set<String> extra = new TreeSet<>(raised);
            extra.removeAll(expected);
            truePositives += expected.size() - missed.size();
            falseNegatives += missed.size();
            falsePositives += extra.size();
            if (expected.isEmpty()) {
                cleanCases++;
                if (!raised.isEmpty()) {
                    cleanCasesFlagged++;
                }
            }
            String verdict = missed.isEmpty() && extra.isEmpty() ? "ok" : "missed " + missed + " extra " + extra;
            rows.add("| " + id + " | " + expected + " | " + raised + " | " + verdict + " |");
        }
        double recall = ratio(truePositives, truePositives + falseNegatives);
        double precision = ratio(truePositives, truePositives + falsePositives);
        double cleanRate = ratio(cleanCasesFlagged, cleanCases);
        String report = report(cases.size(), cleanCases, truePositives, falseNegatives, falsePositives,
                cleanCasesFlagged, recall, precision, cleanRate, rows);
        Path out = Path.of("target", "benchmark-report.md");
        Files.createDirectories(out.getParent());
        Files.writeString(out, report, StandardCharsets.UTF_8);
        System.out.println(report);

        assertTrue(recall >= MIN_RECALL, "recall " + recall + " fell below " + MIN_RECALL + "\n" + report);
        assertTrue(precision >= MIN_PRECISION, "precision " + precision + " fell below " + MIN_PRECISION + "\n" + report);
        assertTrue(cleanRate <= MAX_CLEAN_FALSE_POSITIVE_RATE,
                "clean-case false-positive rate " + cleanRate + " exceeded " + MAX_CLEAN_FALSE_POSITIVE_RATE + "\n" + report);
    }

    @Test
    void demoPullRequestStillRaisesEveryPlantedBug() throws IOException {
        String diff = Files.readString(repoRoot().resolve("demo/fixtures/pr-12.diff"), StandardCharsets.UTF_8);
        List<FindingDraft> findings = new ArrayList<>();
        analyzers.forEach(analyzer -> findings.addAll(analyzer.analyze(diff)));
        Set<String> raised = new TreeSet<>(findings.stream().map(FindingDraft::category).toList());
        for (String planted : List.of("sql_injection", "hardcoded_secret", "n_plus_one", "layering")) {
            assertTrue(raised.contains(planted), "demo PR no longer raises " + planted + "; raised " + raised);
        }
        List<String> nPlusOneFiles = findings.stream()
                .filter(finding -> finding.category().equals("n_plus_one"))
                .map(FindingDraft::file)
                .toList();
        assertEquals(List.of("src/main/java/com/acme/search/ItemSearch.java"), nPlusOneFiles,
                "only the query inside the loop is an N+1");
    }

    @SuppressWarnings("unchecked")
    static List<Map<String, Object>> loadCases() throws IOException {
        String yaml = Files.readString(repoRoot().resolve("demo/benchmark/cases.yml"), StandardCharsets.UTF_8);
        Map<String, Object> root = new Yaml(new SafeConstructor(new LoaderOptions())).load(yaml);
        return (List<Map<String, Object>>) root.get("cases");
    }

    static Path repoRoot() {
        Path dir = Path.of("").toAbsolutePath();
        while (dir != null && !Files.exists(dir.resolve("demo/benchmark/cases.yml"))) {
            dir = dir.getParent();
        }
        if (dir == null) {
            throw new IllegalStateException("demo/benchmark/cases.yml not found above " + Path.of("").toAbsolutePath());
        }
        return dir;
    }

    static List<String> asStrings(Object value) {
        if (value == null) {
            return List.of();
        }
        return ((List<?>) value).stream().map(String::valueOf).toList();
    }

    private static double ratio(int numerator, int denominator) {
        return denominator == 0 ? 0.0 : numerator / (double) denominator;
    }

    private static String report(int total, int clean, int tp, int fn, int fp, int cleanFlagged,
                                 double recall, double precision, double cleanRate, List<String> rows) {
        StringBuilder out = new StringBuilder();
        out.append("# Specialist benchmark\n\n");
        out.append(String.format(Locale.ROOT, "Cases: %d (%d with planted bugs, %d clean)%n%n", total, total - clean, clean));
        out.append(String.format(Locale.ROOT, "Recall: %.3f (%d of %d expected categories raised)%n", recall, tp, tp + fn));
        out.append(String.format(Locale.ROOT, "Precision: %.3f (%d unexpected categories raised)%n", precision, fp));
        out.append(String.format(Locale.ROOT, "Clean cases with any finding: %d of %d (%.3f)%n%n", cleanFlagged, clean, cleanRate));
        out.append("| Case | Expected | Raised | Result |\n| --- | --- | --- | --- |\n");
        rows.forEach(row -> out.append(row).append('\n'));
        return out.toString();
    }
}
