package com.dravorax.essentialsdx.user;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class PlayerSpeedCrashTest {
    @TempDir Path root;
    @ParameterizedTest @ValueSource(strings = {"SAVED", "RESET"})
    void committedPreferencesSurviveAbruptJvmExit(String stage) throws Exception {
        var file = root.resolve("speeds.sqlite"); var id = UUID.randomUUID(); var log = root.resolve("child.log");
        var executable = Path.of(System.getProperty("java.home"), "bin",
                System.getProperty("os.name").startsWith("Windows") ? "java.exe" : "java");
        var process = new ProcessBuilder(executable.toString(), "-Xms16m", "-Xmx128m", "-cp",
                System.getProperty("edx.test.classpath"), PlayerSpeedCrashProbe.class.getName(),
                file.toString(), id.toString(), stage).redirectErrorStream(true).redirectOutput(log.toFile()).start();
        try {
            assertTrue(process.waitFor(45, TimeUnit.SECONDS), "Speed crash child timed out");
            assertEquals(0, process.exitValue(), Files.readString(log));
        } finally { if (process.isAlive()) process.destroyForcibly().waitFor(5, TimeUnit.SECONDS); }
        try (var store = new PlayerSpeedRepository(file, mock(PlatformScheduler.class))) {
            assertEquals(new PlayerSpeedRepository.Speeds(stage.equals("RESET") ? null : 4, 3), store.find(id).orElseThrow());
        }
    }
}
