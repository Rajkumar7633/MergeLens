package com.reviewbot.worker;

import com.reviewbot.agent.DiffAnalyzer;
import com.reviewbot.agent.FindingDraft;
import com.reviewbot.common.model.AgentType;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

@Component
public class TestAnalyzer implements DiffAnalyzer {
    @Override
    public AgentType type() {
        return AgentType.TEST;
    }

    @Override
    public List<FindingDraft> analyze(String diff) {
        List<FindingDraft> findings = new ArrayList<>();
        for (DiffLines.Added line : DiffLines.added(diff)) {
            String path = line.file().replace('\\', '/');
            if (!path.contains("src/main/") || path.contains("src/test/")) {
                continue;
            }
            if (line.text().contains("public ") && (line.text().contains("(") || line.text().contains("class "))) {
                findings.add(SecurityAnalyzer.finding(line, "MEDIUM", "missing_tests",
                        "Changed production logic has no test in this diff. Add a unit test that fails on the bug and passes on the fix.", 0.74));
                return findings;
            }
        }
        return findings;
    }
}
