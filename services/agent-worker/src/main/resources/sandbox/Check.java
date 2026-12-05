import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Pattern;

/**
 * Trusted check executed inside the sandbox container. buggy.txt and fixed.txt are read as text and
 * matched against detectors. They are never compiled or executed.
 * Exit 0 only when the detector flags the buggy text and the fixed text passes.
 */
public class Check {
    private static final Pattern SQL_CONCAT = Pattern.compile("(?i)\".*\\b(select|insert|update|delete)\\b.*\".*\\+");
    private static final Pattern SECRET = Pattern.compile("(?i)(password|secret|api[_-]?key)\\s*=\\s*\"[^\"]{6,}\"");

    public static void main(String[] args) throws Exception {
        Path work = Path.of(args.length > 0 ? args[0] : "/work");
        String buggy = Files.readString(work.resolve("buggy.txt"), StandardCharsets.UTF_8);
        String fixed = Files.readString(work.resolve("fixed.txt"), StandardCharsets.UTF_8);
        boolean failsOnBug = flagged(buggy);
        boolean passesOnFix = !flagged(fixed);
        System.out.println("failsOnBug=" + failsOnBug + " passesOnFix=" + passesOnFix);
        System.exit(failsOnBug && passesOnFix ? 0 : 1);
    }

    static boolean flagged(String source) {
        return SQL_CONCAT.matcher(source).find() || SECRET.matcher(source).find();
    }
}
