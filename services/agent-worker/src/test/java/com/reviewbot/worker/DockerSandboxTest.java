package com.reviewbot.worker;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DockerSandboxTest {
    private static final String SQL_PATCH = """
            diff --git a/src/main/java/A.java b/src/main/java/A.java
            +++ b/src/main/java/A.java
            @@ -1,1 +1,2 @@
             class A {
            +String sql = "SELECT * FROM items WHERE name = '" + q + "'";
            """;

    /** Runs the same trusted Check.java the container runs, with the local JDK standing in for docker. */
    private static final DockerSandbox.CommandRunner LOCAL_JAVA = (command, timeout) -> {
        String mount = command.get(command.indexOf("-v") + 1);
        Path host = Path.of(mount.substring(0, mount.lastIndexOf(":/work")));
        String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        return new DockerSandbox.ProcessRunner().run(
                List.of(java, host.resolve("Check.java").toString(), host.toString()), timeout);
    };

    @Test
    void keepsAFindingOnlyWhenTheCheckFailsOnTheBugAndPassesOnTheFix() {
        DockerSandbox.Result result = new DockerSandbox(LOCAL_JAVA, true).run(SQL_PATCH);
        assertTrue(result.failsOnBug(), result.output());
        assertTrue(result.passesOnFix(), result.output());
        assertTrue(result.kept());
        assertEquals("docker", result.mode());
        assertTrue(result.observation().startsWith("kept=true"));
    }

    @Test
    void cleanCodeIsNotKeptBecauseTheCheckDoesNotFailOnIt() {
        String clean = SQL_PATCH.replace("\"SELECT * FROM items WHERE name = '\" + q + \"'\"", "\"SELECT * FROM items WHERE name = ?\"");
        DockerSandbox.Result result = new DockerSandbox(LOCAL_JAVA, true).run(clean);
        assertFalse(result.failsOnBug(), result.output());
        assertFalse(result.kept());
    }

    @Test
    void missingDockerDropsTheFinding() {
        DockerSandbox.Result result = new DockerSandbox((command, timeout) -> {
            throw new AssertionError("must not run without docker");
        }, false).run(SQL_PATCH);
        assertFalse(result.kept());
        assertEquals("unavailable", result.mode());
        assertTrue(result.observation().contains("kept=false"));
    }

    @Test
    void timeoutDropsTheFinding() {
        DockerSandbox.Result result = new DockerSandbox((command, timeout) -> new DockerSandbox.Execution(-1, "", true), true)
                .run(SQL_PATCH);
        assertFalse(result.kept());
        assertEquals("timeout", result.mode());
    }

    @Test
    void containerIsIsolated() {
        List<String> command = DockerSandbox.dockerRun(Path.of("work"));
        assertEquals("none", command.get(command.indexOf("--network") + 1));
        assertEquals("ALL", command.get(command.indexOf("--cap-drop") + 1));
        assertTrue(command.contains("--read-only"));
        assertTrue(command.get(command.indexOf("-v") + 1).endsWith(":/work:ro"));
        assertEquals("65534:65534", command.get(command.indexOf("--user") + 1));
    }
}
