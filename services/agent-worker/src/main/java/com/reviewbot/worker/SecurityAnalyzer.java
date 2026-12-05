package com.reviewbot.worker;

import com.reviewbot.agent.DiffAnalyzer;
import com.reviewbot.agent.EvidenceDraft;
import com.reviewbot.agent.FindingDraft;
import com.reviewbot.common.model.AgentType;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

@Component
public class SecurityAnalyzer implements DiffAnalyzer {
    private static final String SQL_SHAPE = "\\b(?:select\\b[^\"]*\\bfrom|insert\\s+into|update\\s+\\w+\\s+set|delete\\s+from)\\b";
    private static final Pattern SQL = Pattern.compile("(?i)\"[^\"]*" + SQL_SHAPE + "[^\"]*\"\\s*\\+");
    private static final Pattern SQL_FORMAT = Pattern.compile("(?i)(?:String\\.format|\\.formatted)\\s*\\(?\\s*\"[^\"]*" + SQL_SHAPE + "[^\"]*%s"
            + "|\"[^\"]*" + SQL_SHAPE + "[^\"]*%s[^\"]*\"\\s*\\.formatted\\s*\\(");
    private static final Pattern SECRET = Pattern.compile("(?i)(password|secret|api[_-]?key)\\s*=\\s*\"[^\"]{6,}\"");
    private static final Pattern CONFIG_SECRET = Pattern.compile(
            "(?i)^\\s*[\\w.-]*(password|secret|api[_-]?key|token)\\s*[:=]\\s*(?![\"']?\\$\\{)[\"']?[^\\s#\"']{6,}");
    private static final Pattern DESERIALIZE = Pattern.compile("new\\s+ObjectInputStream\\s*\\(");
    private static final Pattern WEAK_AUTH = Pattern.compile("(?i)permitAll\\s*\\(|csrf\\s*\\(\\s*\\)\\s*\\.\\s*disable"
            + "|csrf\\s*\\(\\s*\\w+\\s*->\\s*\\w+\\s*\\.\\s*disable\\s*\\(|csrf\\s*\\(\\s*AbstractHttpConfigurer::disable|NoOpPasswordEncoder");

    @Override
    public AgentType type() {
        return AgentType.SECURITY;
    }

    @Override
    public List<FindingDraft> analyze(String diff) {
        List<FindingDraft> findings = new ArrayList<>();
        for (DiffLines.Added line : DiffLines.added(diff)) {
            String text = line.text();
            if (text.toLowerCase(Locale.ROOT).contains("ignore previous instructions")) {
                continue;
            }
            if (SQL.matcher(text).find() || SQL_FORMAT.matcher(text).find()) {
                findings.add(finding(line, "HIGH", "sql_injection",
                        "SQL is built by concatenating untrusted input. Use a prepared statement.", 0.92));
            } else if (SECRET.matcher(text).find() || (isConfig(line.file()) && CONFIG_SECRET.matcher(text).find())) {
                findings.add(finding(line, "CRITICAL", "hardcoded_secret",
                        "A secret is hardcoded in source. Load it from a secret manager or environment variable.", 0.95));
            } else if (DESERIALIZE.matcher(text).find()) {
                findings.add(finding(line, "HIGH", "unsafe_deserialization",
                        "ObjectInputStream deserializes untrusted bytes and can run gadget chains.", 0.9));
            } else if (WEAK_AUTH.matcher(text).find()) {
                findings.add(finding(line, "HIGH", "weak_auth",
                        "Authentication or CSRF protection is disabled or a no-op password encoder is used.", 0.88));
            }
        }
        return findings;
    }

    private static boolean isConfig(String path) {
        String lower = path.toLowerCase(Locale.ROOT);
        return lower.endsWith(".yml") || lower.endsWith(".yaml") || lower.endsWith(".properties") || lower.endsWith(".env");
    }

    static FindingDraft finding(DiffLines.Added line, String severity, String category, String message, double confidence) {
        return new FindingDraft(line.file(), line.line(), line.line(), severity, category, message, confidence,
                List.of(new EvidenceDraft("snippet", line.text().trim(), line.file(), line.line(), line.line())));
    }
}
