package com.reviewbot.worker;

import com.reviewbot.agent.DiffAnalyzer;
import com.reviewbot.agent.FindingDraft;
import com.reviewbot.common.model.AgentType;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

@Component
public class DesignAnalyzer implements DiffAnalyzer {
    @Override
    public AgentType type() {
        return AgentType.DESIGN;
    }

    @Override
    public List<FindingDraft> analyze(String diff) {
        List<FindingDraft> findings = new ArrayList<>();
        for (DiffLines.Added line : DiffLines.added(diff)) {
            String path = line.file().toLowerCase(Locale.ROOT);
            String text = line.text();
            if (path.contains("controller") && text.contains("Repository")) {
                findings.add(SecurityAnalyzer.finding(line, "MEDIUM", "layering",
                        "A controller depends on a repository. Keep persistence behind an application service.", 0.8));
            } else if (path.contains("/service/") && text.contains("class ") && text.contains("DAO")) {
                findings.add(SecurityAnalyzer.finding(line, "LOW", "naming",
                        "A service type is named like a DAO. Name it for the use case, not the storage mechanism.", 0.7));
            } else if (text.contains("== null") && text.contains("return null")) {
                findings.add(SecurityAnalyzer.finding(line, "LOW", "null_contract",
                        "A null is returned to callers. Return an empty value or raise a domain error.", 0.66));
            }
        }
        return findings;
    }
}
