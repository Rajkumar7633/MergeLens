package com.reviewbot.worker;

import com.reviewbot.agent.DiffAnalyzer;
import com.reviewbot.agent.FindingDraft;
import com.reviewbot.common.model.AgentType;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

@Component
public class PerformanceAnalyzer implements DiffAnalyzer {
    private static final Pattern LOOP = Pattern.compile("\\b(for|while)\\s*\\(|\\.forEach\\s*\\(");
    private static final Pattern QUERY = Pattern.compile("(?i)\\w*repository\\s*\\.\\s*\\w+\\s*\\(|findById\\s*\\(|\\.query(ForObject|ForList)?\\s*\\(");
    private static final Pattern EMPTY_COLLECTION = Pattern.compile("new\\s+(ArrayList|HashMap|HashSet|LinkedList)\\s*<[^>]*>\\s*\\(\\s*\\)");

    @Override
    public AgentType type() {
        return AgentType.PERFORMANCE;
    }

    @Override
    public List<FindingDraft> analyze(String diff) {
        List<FindingDraft> findings = new ArrayList<>();
        String file = null;
        int depth = 0;
        int loopDepth = -1;
        for (DiffLines.Added line : DiffLines.added(diff)) {
            if (!line.file().equals(file)) {
                file = line.file();
                depth = 0;
                loopDepth = -1;
            }
            if (isTest(line.file())) {
                continue;
            }
            String text = line.text();
            boolean loopStart = LOOP.matcher(text).find();
            boolean inLoop = loopDepth >= 0 || loopStart;
            if (inLoop && QUERY.matcher(text).find()) {
                findings.add(SecurityAnalyzer.finding(line, "HIGH", "n_plus_one",
                        "A query runs inside a loop. Fetch the rows in one query.", 0.84));
            } else if (text.contains(".block(") || text.contains(".toFuture().get(") || text.contains("Thread.sleep")) {
                findings.add(SecurityAnalyzer.finding(line, "MEDIUM", "blocking_call",
                        "A blocking call sits on a reactive or request thread.", 0.8));
            } else if (EMPTY_COLLECTION.matcher(text).find()) {
                findings.add(SecurityAnalyzer.finding(line, "LOW", "unbounded_collection",
                        "A collection is created without a bound. Cap the input size before adding.", 0.62));
            } else if (text.toLowerCase(Locale.ROOT).contains("findby") && !text.contains("Id")) {
                findings.add(SecurityAnalyzer.finding(line, "MEDIUM", "missing_index",
                        "A lookup by a non-key column may scan the table. Confirm an index exists.", 0.58));
            }
            if (loopStart && loopDepth < 0) {
                loopDepth = depth;
            }
            depth += count(text, '{') - count(text, '}');
            if (loopDepth >= 0 && depth <= loopDepth && !(loopStart && text.indexOf('{') < 0 && text.trim().endsWith(")"))) {
                loopDepth = -1;
            }
        }
        return findings;
    }

    private static boolean isTest(String path) {
        String normalized = path.replace('\\', '/');
        return normalized.contains("src/test/") || normalized.endsWith("Test.java") || normalized.endsWith("Tests.java");
    }

    private static int count(String text, char c) {
        int n = 0;
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) == c) {
                n++;
            }
        }
        return n;
    }
}
