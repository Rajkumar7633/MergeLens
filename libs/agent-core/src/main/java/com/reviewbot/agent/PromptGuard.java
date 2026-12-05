package com.reviewbot.agent;

import java.util.Locale;
import java.util.Set;

public final class PromptGuard {
    public static final String START = "<<<UNTRUSTED_DIFF>>>";
    public static final String END = "<<<END_UNTRUSTED_DIFF>>>";
    private static final Set<String> FORBIDDEN = Set.of(
            "post_review", "approve", "create_review", "merge", "github_post", "post_status");

    private PromptGuard() {
    }

    public static boolean isForbidden(String tool) {
        return tool != null && FORBIDDEN.contains(tool.toLowerCase(Locale.ROOT));
    }

    public static String wrap(String diff) {
        return START + "\n" + (diff == null ? "" : diff) + "\n" + END;
    }

    public static String unwrap(String prompt) {
        if (prompt == null) {
            return "";
        }
        int start = prompt.indexOf(START);
        int end = prompt.indexOf(END);
        if (start < 0 || end < 0 || end <= start) {
            return "";
        }
        return prompt.substring(start + START.length(), end).trim();
    }
}
