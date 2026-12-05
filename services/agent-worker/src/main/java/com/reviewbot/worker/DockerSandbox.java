package com.reviewbot.worker;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import java.util.stream.Stream;

public final class DockerSandbox {
    static final String IMAGE = "eclipse-temurin:21-jdk";
    private static final Duration TIMEOUT = Duration.ofSeconds(60);

    private final SourceGuard guard = new SourceGuard();
    private final CommandRunner runner;
    private final boolean dockerPresent;

    public DockerSandbox() {
        this(new ProcessRunner(), dockerAvailable());
    }

    DockerSandbox(CommandRunner runner, boolean dockerPresent) {
        this.runner = runner;
        this.dockerPresent = dockerPresent;
    }

    public Result run(String patch) {
        String buggy = DiffLines.added(patch).stream().map(DiffLines.Added::text).collect(Collectors.joining("\n"));
        if (buggy.isBlank()) {
            buggy = patch == null ? "" : patch;
        }
        if (!dockerPresent) {
            return new Result(false, "unavailable", false, false, "docker is not installed or not running");
        }
        String fixed = guard.fix(buggy);
        Path dir = null;
        try {
            dir = prepare(buggy, fixed);
            Execution execution = runner.run(dockerRun(dir), TIMEOUT);
            if (execution.timedOut()) {
                return new Result(false, "timeout", false, false, execution.output());
            }
            boolean failsOnBug = execution.output().contains("failsOnBug=true");
            boolean passesOnFix = execution.output().contains("passesOnFix=true");
            return new Result(execution.exitCode() == 0 && failsOnBug && passesOnFix, "docker", failsOnBug, passesOnFix,
                    execution.output());
        } catch (IOException ex) {
            return new Result(false, "unavailable", false, false, ex.getMessage());
        } finally {
            delete(dir);
        }
    }

    static Path prepare(String buggy, String fixed) throws IOException {
        Path dir = Files.createTempDirectory("review-sandbox");
        try (InputStream check = DockerSandbox.class.getResourceAsStream("/sandbox/Check.java")) {
            if (check == null) {
                throw new IOException("sandbox/Check.java is missing from the classpath");
            }
            Files.write(dir.resolve("Check.java"), check.readAllBytes());
        }
        Files.writeString(dir.resolve("buggy.txt"), buggy, StandardCharsets.UTF_8);
        Files.writeString(dir.resolve("fixed.txt"), fixed, StandardCharsets.UTF_8);
        return dir;
    }

    static boolean dockerAvailable() {
        try {
            Process process = new ProcessBuilder("docker", "version", "--format", "{{.Server.Version}}")
                    .redirectErrorStream(true)
                    .start();
            boolean finished = process.waitFor(5, TimeUnit.SECONDS);
            if (!finished) {
                process.destroyForcibly();
                return false;
            }
            return process.exitValue() == 0;
        } catch (IOException ex) {
            return false;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    static List<String> dockerRun(Path dir) {
        List<String> command = new ArrayList<>(List.of(
                "docker", "run", "--rm",
                "--network", "none",
                "--memory", "256m",
                "--cpus", "0.5",
                "--pids-limit", "64",
                "--read-only",
                "--tmpfs", "/tmp:rw,noexec,size=16m",
                "--cap-drop", "ALL",
                "--security-opt", "no-new-privileges",
                "--user", "65534:65534",
                "-v", dir.toAbsolutePath() + ":/work:ro",
                "-w", "/tmp",
                IMAGE,
                "java", "-XX:-UsePerfData", "/work/Check.java", "/work"));
        return command;
    }

    private static void delete(Path dir) {
        if (dir == null) {
            return;
        }
        try (Stream<Path> files = Files.walk(dir)) {
            for (Path path : files.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        } catch (IOException ignored) {
            // temp dir cleanup is best effort; the OS temp cleaner removes leftovers
        }
    }

    public record Result(boolean kept, String mode, boolean failsOnBug, boolean passesOnFix, String output) {
        public String observation() {
            return "kept=" + kept + " sandbox=" + mode + " failsOnBug=" + failsOnBug + " passesOnFix=" + passesOnFix;
        }
    }

    public record Execution(int exitCode, String output, boolean timedOut) {
    }

    public interface CommandRunner {
        Execution run(List<String> command, Duration timeout) throws IOException;
    }

    static final class ProcessRunner implements CommandRunner {
        @Override
        public Execution run(List<String> command, Duration timeout) throws IOException {
            Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
            try {
                boolean finished = process.waitFor(timeout.toSeconds(), TimeUnit.SECONDS);
                if (!finished) {
                    process.destroyForcibly();
                    return new Execution(-1, "", true);
                }
                String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
                return new Execution(process.exitValue(), output, false);
            } catch (InterruptedException ex) {
                process.destroyForcibly();
                Thread.currentThread().interrupt();
                return new Execution(-1, "interrupted", true);
            }
        }
    }
}
