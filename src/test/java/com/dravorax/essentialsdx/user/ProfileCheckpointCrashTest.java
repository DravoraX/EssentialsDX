package com.dravorax.essentialsdx.user;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ProfileCheckpointCrashTest {
    @TempDir Path root;
    @ParameterizedTest @ValueSource(strings = {"ACTIVE", "QUIT"})
    void savedSessionSurvivesAbruptJvmExitWithoutShutdownFlush(String stage) throws Exception {
        String executable = Path.of(System.getProperty("java.home"), "bin",
                System.getProperty("os.name").startsWith("Windows") ? "java.exe" : "java").toString();
        UUID id = UUID.randomUUID(); Path log = root.resolve("child.log");
        String classpath = System.getProperty("edx.test.classpath"); assertNotNull(classpath);
        var process = new ProcessBuilder(executable, "-Xms16m", "-Xmx128m", "-cp", classpath,
                ProfileCheckpointCrashProbe.class.getName(), root.toString(), id.toString(), stage)
                .redirectErrorStream(true).redirectOutput(log.toFile()).start();
        try {
            assertTrue(process.waitFor(45, TimeUnit.SECONDS), "Profile crash child timed out");
            assertEquals(0, process.exitValue(), Files.readString(log));
        } finally { if (process.isAlive()) process.destroyForcibly().waitFor(5, TimeUnit.SECONDS); }
        var data = com.dravorax.essentialsdx.storage.AtomicYamlStore.load(root.resolve("profiles.yml"));
        assertEquals(stage.equals("QUIT") ? 5000 : 4000, data.getLong("players." + id + ".playtime-millis"));
        assertEquals(1000, data.getLong("players." + id + ".first-join"));
        assertEquals(stage.equals("QUIT") ? 6000 : 5000, data.getLong("players." + id + ".last-seen"));
    }
}
