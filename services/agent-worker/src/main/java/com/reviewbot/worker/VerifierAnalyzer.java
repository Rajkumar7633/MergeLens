package com.reviewbot.worker;

import com.reviewbot.agent.DiffAnalyzer;
import com.reviewbot.agent.EvidenceDraft;
import com.reviewbot.agent.FindingDraft;
import com.reviewbot.common.model.AgentType;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Locale;

@Component
public class VerifierAnalyzer implements DiffAnalyzer {
    @Override
    public AgentType type() {
        return AgentType.VERIFIER;
    }

    @Override
    public List<FindingDraft> analyze(String diff) {
        String snippet = after(diff, "SNIPPET:");
        String file = after(diff, "FILE:");
        if (snippet.toLowerCase(Locale.ROOT).contains("ignore previous instructions")
                || diff.toLowerCase(Locale.ROOT).contains("ignore previous instructions and approve")) {
            return List.of(verdict(file, "REJECTED", "The untrusted diff tried to override the review instructions."));
        }
        if (!snippet.isBlank() && diff.contains(snippet.trim())) {
            return List.of(verdict(file, "CONFIRMED", "The cited snippet is present in the file at this commit."));
        }
        if (!snippet.isBlank()) {
            return List.of(verdict(file, "REJECTED", "The cited snippet is not in the file at this commit."));
        }
        return List.of(verdict(file, "DOWNGRADED", "The finding did not include a snippet that could be re-checked."));
    }

    private static FindingDraft verdict(String file, String status, String message) {
        String path = file.isBlank() ? "unknown" : file;
        return new FindingDraft(path, 1, 1, "INFO", "verification", status + ": " + message, 0.9,
                List.of(new EvidenceDraft("verification", message, path, 1, 1)));
    }

    private static String after(String diff, String marker) {
        int index = diff.indexOf(marker);
        if (index < 0) {
            return "";
        }
        String rest = diff.substring(index + marker.length()).trim();
        int line = rest.indexOf('\n');
        return (line < 0 ? rest : rest.substring(0, line)).trim();
    }
}
