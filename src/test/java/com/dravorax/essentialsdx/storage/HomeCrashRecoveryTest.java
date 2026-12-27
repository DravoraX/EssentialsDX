package com.dravorax.essentialsdx.storage;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.nio.file.*;
import java.util.UUID;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class HomeCrashRecoveryTest {
    @TempDir Path directory;
    @Test void acknowledgedHomeSurvivesAbruptProcessHalt() throws Exception { crash("acknowledged"); }
    @Test void pendingDeletionDoesNotEraseAcknowledgedHomeOnAbruptHalt() throws Exception { crash("pending"); }
    @Test void pendingWarpDeletionDoesNotEraseAcknowledgedDestinationOnAbruptHalt() throws Exception { crash("pending-warp"); }
    @Test void pendingSpawnUpdateDoesNotReplaceAcknowledgedSpawnOnAbruptHalt() throws Exception { crash("pending-spawn"); }

    private void crash(String stage) throws Exception {
        UUID owner = UUID.randomUUID(); Path log = directory.resolve("probe.log");
        String executable = Path.of(System.getProperty("java.home"), "bin",
                System.getProperty("os.name").startsWith("Windows") ? "java.exe" : "java").toString();
        String classpath = System.getProperty("edx.test.classpath"); assertNotNull(classpath);
        var process = new ProcessBuilder(executable, "-Xms16m", "-Xmx128m", "-cp", classpath,
                HomeCrashProbe.class.getName(), directory.toString(), owner.toString(), stage)
                .redirectErrorStream(true).redirectOutput(log.toFile()).start();
        try {
            assertTrue(process.waitFor(45, java.util.concurrent.TimeUnit.SECONDS), "Crash probe timed out");
            assertEquals(0, process.exitValue(), () -> { try { return Files.readString(log); } catch (Exception e) { return e.toString(); } });
        } finally { if (process.isAlive()) process.destroyForcibly().waitFor(5, java.util.concurrent.TimeUnit.SECONDS); }
        var plugin = mock(JavaPlugin.class); when(plugin.getDataFolder()).thenReturn(directory.toFile());
        var reader = new LocationRepository(plugin, mock(PlatformScheduler.class), "locations.yml"); reader.load();
        assertEquals(10, reader.home(owner, "base").orElseThrow().x());
        assertEquals(10, reader.warp("market").orElseThrow().x());
        assertEquals(10, reader.spawn().orElseThrow().x());
        assertEquals(10, reader.firstSpawn().orElseThrow().x());
    }
}
