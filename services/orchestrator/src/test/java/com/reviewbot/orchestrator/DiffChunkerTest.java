package com.reviewbot.orchestrator;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DiffChunkerTest {
    private static final Pattern HUNK = Pattern.compile("^@@ -(\\d+),(\\d+) \\+(\\d+),(\\d+) @@.*");

    @Test
    void largeJavaHunkSplitsOnMethodBoundariesWithCorrectLineNumbers() {
        String diff = javaDiff(3, 40);
        List<DiffChunk> chunks = new DiffChunker().chunk(diff, 2_800);

        assertEquals(3, chunks.size());
        Map<String, Integer> expected = newLineNumbers(diff);
        int added = 0;
        for (int i = 0; i < chunks.size(); i++) {
            String patch = chunks.get(i).patch();
            assertEquals("src/main/java/com/acme/Big.java", chunks.get(i).path());
            assertTrue(patch.startsWith("diff --git "));
            assertTrue(patch.length() <= 2_800, "chunk " + i + " is " + patch.length() + " chars");
            assertEquals(1, count(patch, "public int method"), "one method per chunk");
            int method = Integer.parseInt(patch.replaceAll("(?s).*public int method(\\d+).*", "$1"));
            assertTrue(patch.contains("@Override // " + method + "\n"), "annotation stays with its method");
            assertTrue(patch.contains("/** Method " + method + " "), "javadoc stays with its method");
            added += verifyHunks(patch, expected);
        }
        assertEquals(count(diff, "\n+    "), added, "every added line survives exactly once");
    }

    @Test
    void controlFlowIsNotADeclaration() {
        assertTrue(DiffChunker.isDeclaration("    public int method1(int value) {"));
        assertTrue(DiffChunker.isDeclaration("    List<String> names(Map<String, Integer> in) {"));
        assertTrue(DiffChunker.isDeclaration("    public Big(String name) {"));
        assertFalse(DiffChunker.isDeclaration("        if (value > 3) {"));
        assertFalse(DiffChunker.isDeclaration("        return compute(value,"));
        assertFalse(DiffChunker.isDeclaration("        for (int i = 0; i < n; i++) {"));
        assertFalse(DiffChunker.isDeclaration("        total = total + value;"));
    }

    @Test
    void smallFilesStayWhole() {
        String diff = javaDiff(1, 3);
        List<DiffChunk> chunks = new DiffChunker().chunk(diff, 12_000);
        assertEquals(1, chunks.size());
        assertEquals(diff, chunks.getFirst().patch());
    }

    private static int verifyHunks(String patch, Map<String, Integer> expected) {
        int added = 0;
        int newLine = -1;
        int oldCount = 0;
        int newCount = 0;
        int declaredOld = 0;
        int declaredNew = 0;
        for (String line : patch.split("\n")) {
            Matcher matcher = HUNK.matcher(line);
            if (matcher.matches()) {
                if (newLine >= 0) {
                    assertEquals(declaredOld, oldCount);
                    assertEquals(declaredNew, newCount);
                }
                newLine = Integer.parseInt(matcher.group(3));
                declaredOld = Integer.parseInt(matcher.group(2));
                declaredNew = Integer.parseInt(matcher.group(4));
                oldCount = 0;
                newCount = 0;
                continue;
            }
            if (newLine < 0) {
                continue;
            }
            char kind = line.isEmpty() ? ' ' : line.charAt(0);
            if (kind == '+' || kind == ' ') {
                assertEquals(expected.get(line.substring(1)), newLine, "line number for " + line);
                newLine++;
                newCount++;
            }
            if (kind == '-' || kind == ' ') {
                oldCount++;
            }
            if (kind == '+') {
                added++;
            }
        }
        assertEquals(declaredOld, oldCount);
        assertEquals(declaredNew, newCount);
        return added;
    }

    private static Map<String, Integer> newLineNumbers(String diff) {
        Map<String, Integer> numbers = new HashMap<>();
        int newLine = 0;
        boolean inHunk = false;
        for (String line : diff.split("\n")) {
            if (line.startsWith("@@")) {
                Matcher matcher = HUNK.matcher(line);
                assertTrue(matcher.matches());
                newLine = Integer.parseInt(matcher.group(3));
                inHunk = true;
                continue;
            }
            if (!inHunk || line.startsWith("-")) {
                continue;
            }
            numbers.put(line.substring(1), newLine++);
        }
        return numbers;
    }

    private static String javaDiff(int methods, int bodyLines) {
        List<String> body = new ArrayList<>();
        body.add(" public class Big {");
        for (int m = 1; m <= methods; m++) {
            body.add("+    /** Method " + m + " documentation. */");
            body.add("+    @Override // " + m);
            body.add("+    public int method" + m + "(int value) {");
            for (int i = 0; i < bodyLines; i++) {
                body.add("+        int local" + m + "_" + i + " = value * " + i + "; // unique line " + m + "-" + i);
            }
            body.add("-        return old" + m + ";");
            body.add("+        return value; // " + m);
            body.add("+    } // end " + m);
        }
        body.add(" }");
        int oldCount = (int) body.stream().filter(line -> !line.startsWith("+")).count();
        int newCount = (int) body.stream().filter(line -> !line.startsWith("-")).count();
        return "diff --git a/src/main/java/com/acme/Big.java b/src/main/java/com/acme/Big.java\n"
                + "--- a/src/main/java/com/acme/Big.java\n"
                + "+++ b/src/main/java/com/acme/Big.java\n"
                + "@@ -10," + oldCount + " +10," + newCount + " @@\n"
                + String.join("\n", body) + "\n";
    }

    private static int count(String text, String needle) {
        int count = 0;
        for (int i = text.indexOf(needle); i >= 0; i = text.indexOf(needle, i + needle.length())) {
            count++;
        }
        return count;
    }
}
