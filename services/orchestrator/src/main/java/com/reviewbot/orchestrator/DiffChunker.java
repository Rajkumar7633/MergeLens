package com.reviewbot.orchestrator;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class DiffChunker {
    private static final Pattern HUNK = Pattern.compile("^@@ -(\\d+)(?:,(\\d+))? \\+(\\d+)(?:,(\\d+))? @@.*");
    private static final Pattern METHOD = Pattern.compile(
            "^\\s*(?:@\\w+(?:\\([^)]*\\))?\\s+)*"
                    + "((?:(?:public|protected|private|static|final|abstract|synchronized|default|native|override|suspend|fun)\\s+)*)"
                    + "(?:<[^>]+>\\s*)?([\\w.$\\[\\]<>,?]+\\s+)?(\\w+)\\s*\\([^;]*$");
    private static final Set<String> KEYWORDS = Set.of(
            "if", "for", "while", "switch", "catch", "return", "new", "else", "do", "try", "synchronized", "throw", "assert");
    private static final Set<String> STRUCTURED = Set.of(".java", ".kt", ".kts", ".scala", ".groovy", ".cs");
    private static final int CONTEXT_CHARS = 80;
    private static final int HEADER_RESERVE = 40 + CONTEXT_CHARS;

    public List<DiffChunk> chunk(String diff, int maxChars) {
        List<DiffChunk> chunks = new ArrayList<>();
        if (diff == null || diff.isBlank()) {
            return chunks;
        }
        String[] parts = diff.split("(?=diff --git )");
        for (String part : parts) {
            if (!part.startsWith("diff --git ")) {
                continue;
            }
            String path = pathOf(part);
            if (part.length() <= maxChars) {
                chunks.add(new DiffChunk(path, part));
                continue;
            }
            String header = headerOf(part);
            int budget = Math.max(200, maxChars - header.length());
            List<String> hunks = new ArrayList<>();
            for (String hunk : part.substring(header.length()).split("(?m)(?=^@@ )")) {
                if (!hunk.startsWith("@@")) {
                    continue;
                }
                hunks.addAll(hunk.length() <= budget ? List.of(hunk) : splitHunk(hunk, budget, structured(path)));
            }
            StringBuilder current = new StringBuilder(header);
            for (String hunk : hunks) {
                if (current.length() + hunk.length() > maxChars && current.length() > header.length()) {
                    chunks.add(new DiffChunk(path, current.toString()));
                    current = new StringBuilder(header);
                }
                current.append(hunk);
            }
            if (current.length() > header.length()) {
                chunks.add(new DiffChunk(path, current.toString()));
            }
        }
        return chunks;
    }

    static List<String> splitHunk(String hunk, int maxHunkChars, boolean structured) {
        int budget = Math.max(100, maxHunkChars - HEADER_RESERVE);
        String[] raw = hunk.split("\\R", -1);
        Matcher header = HUNK.matcher(raw[0]);
        if (!header.matches()) {
            return List.of(hunk);
        }
        int oldLine = Integer.parseInt(header.group(1));
        int newLine = Integer.parseInt(header.group(3));
        List<Line> lines = new ArrayList<>();
        for (int i = 1; i < raw.length; i++) {
            String text = raw[i];
            if (text.isEmpty() && i == raw.length - 1) {
                break;
            }
            char kind = text.isEmpty() ? ' ' : text.charAt(0);
            lines.add(new Line(kind, text, oldLine, newLine));
            if (kind == ' ' || kind == '-') {
                oldLine++;
            }
            if (kind == ' ' || kind == '+') {
                newLine++;
            }
        }
        List<Integer> starts = new ArrayList<>();
        starts.add(0);
        if (structured) {
            for (int i = 1; i < lines.size(); i++) {
                if (lines.get(i).kind() != '-' && isDeclaration(lines.get(i).body())) {
                    int start = leadingComments(lines, i);
                    if (start > starts.getLast()) {
                        starts.add(start);
                    }
                }
            }
        }
        List<List<Line>> segments = new ArrayList<>();
        for (int s = 0; s < starts.size(); s++) {
            int end = s + 1 < starts.size() ? starts.get(s + 1) : lines.size();
            segments.addAll(bySize(lines.subList(starts.get(s), end), budget));
        }
        List<String> out = new ArrayList<>();
        List<Line> pending = new ArrayList<>();
        int pendingChars = 0;
        for (List<Line> segment : segments) {
            int size = chars(segment);
            if (!pending.isEmpty() && pendingChars + size > budget) {
                out.add(render(pending));
                pending = new ArrayList<>();
                pendingChars = 0;
            }
            pending.addAll(segment);
            pendingChars += size;
        }
        if (!pending.isEmpty()) {
            out.add(render(pending));
        }
        return out;
    }

    static boolean isDeclaration(String body) {
        Matcher matcher = METHOD.matcher(body);
        if (!matcher.matches()) {
            return false;
        }
        boolean modifiers = !matcher.group(1).isBlank();
        String type = matcher.group(2) == null ? "" : matcher.group(2).trim();
        String name = matcher.group(3);
        if (KEYWORDS.contains(name) || KEYWORDS.contains(type)) {
            return false;
        }
        return modifiers || !type.isEmpty();
    }

    private static int leadingComments(List<Line> lines, int index) {
        int start = index;
        while (start - 1 > 0) {
            Line previous = lines.get(start - 1);
            String trimmed = previous.body().trim();
            boolean attached = trimmed.startsWith("@") || trimmed.startsWith("*") || trimmed.startsWith("/**")
                    || trimmed.startsWith("/*") || trimmed.startsWith("//");
            if (previous.kind() == '-' || !attached) {
                break;
            }
            start--;
        }
        return start;
    }

    private static List<List<Line>> bySize(List<Line> segment, int budget) {
        List<List<Line>> pieces = new ArrayList<>();
        List<Line> current = new ArrayList<>();
        int size = 0;
        for (Line line : segment) {
            int length = line.text().length() + 1;
            if (!current.isEmpty() && size + length > budget) {
                pieces.add(current);
                current = new ArrayList<>();
                size = 0;
            }
            current.add(line);
            size += length;
        }
        if (!current.isEmpty()) {
            pieces.add(current);
        }
        return pieces;
    }

    private static String render(List<Line> lines) {
        Line first = lines.getFirst();
        int oldCount = 0;
        int newCount = 0;
        for (Line line : lines) {
            if (line.kind() == ' ' || line.kind() == '-') {
                oldCount++;
            }
            if (line.kind() == ' ' || line.kind() == '+') {
                newCount++;
            }
        }
        int oldStart = oldCount == 0 ? Math.max(0, first.oldLine() - 1) : first.oldLine();
        int newStart = newCount == 0 ? Math.max(0, first.newLine() - 1) : first.newLine();
        String signature = first.body().trim();
        String context = isDeclaration(first.body())
                ? " " + signature.substring(0, Math.min(signature.length(), CONTEXT_CHARS))
                : "";
        StringBuilder out = new StringBuilder("@@ -").append(oldStart).append(',').append(oldCount)
                .append(" +").append(newStart).append(',').append(newCount).append(" @@").append(context).append('\n');
        for (Line line : lines) {
            out.append(line.text()).append('\n');
        }
        return out.toString();
    }

    private static int chars(List<Line> lines) {
        return lines.stream().mapToInt(line -> line.text().length() + 1).sum();
    }

    private static boolean structured(String path) {
        String lower = path.toLowerCase(Locale.ROOT);
        return STRUCTURED.stream().anyMatch(lower::endsWith);
    }

    static String pathOf(String part) {
        for (String line : part.split("\\R", 6)) {
            if (line.startsWith("+++ b/")) {
                return line.substring("+++ b/".length()).trim();
            }
        }
        int start = part.indexOf(" b/");
        int end = part.indexOf('\n');
        if (start >= 0 && end > start) {
            return part.substring(start + 3, end).trim();
        }
        return "unknown";
    }

    private static String headerOf(String part) {
        int hunk = part.indexOf("\n@@");
        if (hunk < 0) {
            return part.length() > 400 ? part.substring(0, 400) : part;
        }
        return part.substring(0, hunk + 1);
    }

    private record Line(char kind, String text, int oldLine, int newLine) {
        String body() {
            return text.isEmpty() ? "" : text.substring(1);
        }
    }
}
