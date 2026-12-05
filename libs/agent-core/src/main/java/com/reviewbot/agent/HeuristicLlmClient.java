package com.reviewbot.agent;

import com.reviewbot.common.json.Jsons;
import com.reviewbot.common.model.AgentType;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class HeuristicLlmClient implements LlmClient {
    private final List<DiffAnalyzer> analyzers;

    public HeuristicLlmClient(List<DiffAnalyzer> analyzers) {
        this.analyzers = analyzers == null ? List.of() : List.copyOf(analyzers);
    }

    @Override
    public LlmResult complete(LlmRequest request) {
        String system = request.system() == null ? "" : request.system();
        String diff = PromptGuard.unwrap(request.user());
        if (system.contains("AGENT: planner")) {
            return LlmResult.of(plan(diff), request.user());
        }
        AgentType type = agent(system);
        DiffAnalyzer analyzer = analyzers.stream().filter(item -> item.type() == type).findFirst().orElse(null);
        if (type == AgentType.TEST && analyzer != null && !request.user().contains("OBSERVATION:")) {
            List<FindingDraft> found = analyzer.analyze(diff);
            if (!found.isEmpty()) {
                String file = found.getFirst().file();
                String json = "{\"action\":\"TOOL\",\"tool\":\"run_tests\",\"arguments\":{\"template\":\"SOURCE_GUARD\",\"file\":"
                        + Jsons.write(file) + "}}";
                return LlmResult.of(json, request.user());
            }
        }
        if (type == AgentType.TEST && request.user().contains("kept=false")) {
            return LlmResult.of("{\"action\":\"FINISH\",\"findings\":[]}", request.user());
        }
        List<FindingDraft> findings = analyzer == null ? List.of() : analyzer.analyze(diff);
        return LlmResult.of(finish(findings), request.user());
    }

    private static String plan(String diff) {
        boolean sawFile = false;
        boolean code = false;
        for (String line : diff.split("\\R")) {
            if (line.startsWith("diff --git ")) {
                sawFile = true;
                if (!isDoc(line)) {
                    code = true;
                }
            }
        }
        boolean docsOnly = sawFile && !code;
        List<String> agents = docsOnly
                ? List.of("design", "test")
                : List.of("security", "performance", "design", "test");
        String language = diff.contains(".java") ? "java" : docsOnly ? "markdown" : "unknown";
        String size = diff.length() > 20_000 ? "large" : diff.length() > 4_000 ? "medium" : "small";
        return Jsons.write(new Plan(language, List.of(language), size, agents,
                docsOnly ? "Documentation-only diff. Skipping security and performance." : "Code change. Running all specialists."));
    }

    private static boolean isDoc(String gitLine) {
        String lower = gitLine.toLowerCase(Locale.ROOT);
        return lower.endsWith(".md") || lower.endsWith(".txt") || lower.endsWith(".adoc") || lower.endsWith(".rst");
    }

    private static AgentType agent(String system) {
        for (AgentType type : AgentType.values()) {
            if (system.contains("AGENT: " + type.wireName())) {
                return type;
            }
        }
        return AgentType.SECURITY;
    }

    private static String finish(List<FindingDraft> findings) {
        return Jsons.write(new FinishPayload("FINISH", findings));
    }

    private record Plan(String language, List<String> domains, String size, List<String> agents, String reasoning) {
    }

    private record FinishPayload(String action, List<FindingDraft> findings) {
    }
}
