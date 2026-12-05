package com.reviewbot.worker;

import java.util.ArrayList;
import java.util.List;

public final class DiffLines {
    public record Added(String file, int line, String text) {
    }

    private DiffLines() {
    }

    public static List<Added> added(String diff) {
        List<Added> lines = new ArrayList<>();
        if (diff == null) {
            return lines;
        }
        String file = "unknown";
        int newLine = 0;
        boolean inHunk = false;
        for (String raw : diff.split("\\R")) {
            if (raw.startsWith("diff --git ")) {
                inHunk = false;
                continue;
            }
            if (raw.startsWith("+++ b/")) {
                file = raw.substring("+++ b/".length()).trim();
                continue;
            }
            if (raw.startsWith("@@")) {
                newLine = newStart(raw);
                inHunk = true;
                continue;
            }
            if (!inHunk) {
                continue;
            }
            if (raw.startsWith("+") && !raw.startsWith("+++")) {
                lines.add(new Added(file, newLine, raw.substring(1)));
                newLine++;
            } else if (raw.startsWith("-") && !raw.startsWith("---")) {
                continue;
            } else {
                newLine++;
            }
        }
        return lines;
    }

    private static int newStart(String hunk) {
        int plus = hunk.indexOf('+');
        if (plus < 0) {
            return 1;
        }
        int end = plus + 1;
        while (end < hunk.length() && Character.isDigit(hunk.charAt(end))) {
            end++;
        }
        try {
            return Integer.parseInt(hunk.substring(plus + 1, end));
        } catch (NumberFormatException ex) {
            return 1;
        }
    }
}
