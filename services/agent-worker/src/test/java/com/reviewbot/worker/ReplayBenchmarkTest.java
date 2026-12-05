package com.reviewbot.worker;

import com.reviewbot.agent.AgentLoop;
import com.reviewbot.agent.Budget;
import com.reviewbot.agent.DiffAnalyzer;
import com.reviewbot.agent.FindingDraft;
import com.reviewbot.agent.LlmClient;
import com.reviewbot.agent.LlmConfiguration;
import com.reviewbot.agent.LoopState;
import com.reviewbot.agent.PromptGuard;
import com.reviewbot.agent.ToolResult;
import com.reviewbot.common.config.ReviewBotProperties;
import com.reviewbot.common.hash.Fingerprint;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

@EnabledIfSystemProperty(named = "reviewbot.replay", matches = "true")
class ReplayBenchmarkTest {
    private final List<DiffAnalyzer> analyzers = List.of(
            new SecurityAnalyzer(), new PerformanceAnalyzer(), new DesignAnalyzer(), new TestAnalyzer());
    private final ReviewBotProperties properties = new ReviewBotProperties();

    @Test
    void compareSpecialistsOnSavedDiffs() throws IOException {
        List<ReplayCase> cases = new ArrayList<>();
        for (var fixture : BenchmarkTest.loadCases()) {
            cases.add(new ReplayCase((String) fixture.get("id"), (String) fixture.get("diff"),
                    new TreeSet<>(BenchmarkTest.asStrings(fixture.get("expected")))));
        }
        String patch = System.getProperty("reviewbot.replay.patch");
        if (patch != null) {
            String expected = System.getProperty("reviewbot.replay.expected");
            Set<String> gold = expected == null ? null : Arrays.stream(expected.split(","))
                    .map(String::strip).map(item -> item.toLowerCase(Locale.ROOT)).filter(item -> !item.isEmpty())
                    .collect(Collectors.toCollection(TreeSet::new));
            cases = List.of(new ReplayCase("Saved patch", Files.readString(Path.of(patch)), gold));
        }

        var report = new StringBuilder("# Review replay\n\n")
                .append("Specialist results with saved input and replay-only tools. Quality is measured by category. ")
                .append("Duplicates use the same fingerprint as the worker. Heuristic tokens are estimates.\n\n");
        appendReport(report, "heuristic", cases);
        if (Boolean.getBoolean("reviewbot.replay.groq")) {
            String key = System.getenv("REVIEWBOT_LLM_API_KEY");
            if (key == null || key.isBlank()) {
                throw new IllegalArgumentException("Set REVIEWBOT_LLM_API_KEY to run the Groq comparison");
            }
            properties.getLlm().setApiKey(key);
            properties.getLlm().setApiModel(System.getenv().getOrDefault("REVIEWBOT_LLM_API_MODEL", ""));
            appendReport(report, "groq", cases);
        }
        Path out = Path.of(System.getProperty("reviewbot.replay.report", "target/replay-report.md")).toAbsolutePath();
        Files.createDirectories(out.getParent());
        Files.writeString(out, report);
        System.out.println(report);
    }

    private void appendReport(StringBuilder report, String provider, List<ReplayCase> cases) {
        properties.getLlm().setProvider(provider);
        var beans = new DefaultListableBeanFactory();
        for (DiffAnalyzer analyzer : analyzers) {
            beans.registerSingleton(analyzer.type().wireName(), analyzer);
        }
        LlmClient client = new LlmConfiguration().llmClient(properties, beans.getBeanProvider(DiffAnalyzer.class));
        report.append("## ").append(provider).append("\n\n")
                .append("| Case | Expected | Raised | Missed | Extra | Duplicates | Time (ms) | Tokens | Status |\n")
                .append("| --- | --- | --- | --- | --- | ---: | ---: | ---: | --- |\n");
        int completed = 0;
        int caught = 0;
        int missed = 0;
        int extra = 0;
        long elapsed = 0;
        long tokens = 0;
        for (ReplayCase sample : cases) {
            var outcome = replay(client, sample);
            elapsed += outcome.millis();
            tokens += outcome.tokens();
            var missing = new TreeSet<String>();
            var unexpected = new TreeSet<String>();
            boolean scored = outcome.status().equals("Complete") && sample.expected() != null;
            if (outcome.status().equals("Complete")) completed++;
            if (scored) {
                missing.addAll(sample.expected());
                missing.removeAll(outcome.categories());
                unexpected.addAll(outcome.categories());
                unexpected.removeAll(sample.expected());
                caught += sample.expected().size() - missing.size();
                missed += missing.size();
                extra += unexpected.size();
            }
            report.append("| %s | %s | %s | %s | %s | %d | %d | %d | %s |%n".formatted(sample.name(),
                    sample.expected() == null ? "—" : sample.expected(),
                    outcome.categories(), scored ? missing : "—", scored ? unexpected : "—",
                    outcome.duplicates(), outcome.millis(), outcome.tokens(), outcome.status()));
        }
        report.append("\nCompleted %d/%d cases. Precision %s. Recall %s. Total %d ms and %d tokens.\n\n"
                .formatted(completed, cases.size(), ratio(caught, caught + extra), ratio(caught, caught + missed), elapsed, tokens));
    }

    private Outcome replay(LlmClient client, ReplayCase sample) {
        long started = System.nanoTime();
        var budget = new Budget(properties.getBudget().getMaxSteps(), properties.getBudget().getMaxTokens());
        var loop = new AgentLoop(client, request -> new ToolResult("Tool unavailable in saved-diff replay.", false), budget, null);
        Set<String> categories = new TreeSet<>();
        Set<String> seen = new HashSet<>();
        int duplicates = 0;
        int tokens = 0;
        boolean fallback = false;
        boolean complete = true;
        for (DiffAnalyzer analyzer : analyzers) {
            var state = loop.run(new LoopState(), TaskRunner.systemPrompt(analyzer.type().wireName(), "review"),
                    PromptGuard.wrap(sample.patch()));
            tokens += state.getTokens();
            complete &= state.isFinished();
            fallback |= state.isReducedConfidence();
            for (FindingDraft finding : state.getFindings()) {
                String category = finding.category().toLowerCase(Locale.ROOT);
                categories.add(category);
                if (!seen.add(Fingerprint.of(finding.file(), category, finding.message()))) duplicates++;
            }
        }
        String status = fallback ? "Fallback" : complete ? "Complete" : "Incomplete";
        return new Outcome(categories, duplicates, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started), tokens, status);
    }

    private static String ratio(int numerator, int denominator) {
        return denominator == 0 ? "—" : String.format(Locale.ROOT, "%.3f", numerator / (double) denominator);
    }

    private record ReplayCase(String name, String patch, Set<String> expected) {}
    private record Outcome(Set<String> categories, int duplicates, long millis, int tokens, String status) {}
}
