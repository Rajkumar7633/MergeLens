package com.reviewbot.worker;

import java.util.regex.Pattern;

public final class SourceGuard {
    private static final Pattern SQL_CONCAT = Pattern.compile("(?i)\".*\\b(select|insert|update|delete)\\b.*\".*\\+");
    private static final Pattern SECRET = Pattern.compile("(?i)(password|secret|api[_-]?key)\\s*=\\s*\"[^\"]{6,}\"");

    public boolean kept(String buggySource) {
        if (buggySource == null || buggySource.isBlank() || passes(buggySource)) {
            return false;
        }
        return passes(fix(buggySource));
    }

    public String fix(String source) {
        String fixed = source.replaceAll(
                "(?i)\"[^\"]*\\b(?:select|insert|update|delete)\\b[^\"]*\"\\s*\\+\\s*\\w+(?:\\s*\\+\\s*\"[^\"]*\")?",
                "\"SELECT ?\"");
        return fixed.replaceAll(
                "(?i)(password|secret|api[_-]?key)\\s*=\\s*\"[^\"]+\"",
                "$1 = System.getenv(\"SECRET\")");
    }

    public boolean passes(String source) {
        return !SQL_CONCAT.matcher(source).find() && !SECRET.matcher(source).find();
    }
}
