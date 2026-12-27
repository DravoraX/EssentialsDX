package com.dravorax.essentialsdx.regional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RegionalLegacyLinkageTest {
    @TempDir Path temporary;

    @Test void olderWorkerCanLoadRegionalListenersAndRejectsNetworkModeEarly() throws Exception {
        Path sdk = Path.of("libs/MultiRegionDX-API-1.0.5-beta.5.jar").toRealPath();
        String testClasspath = System.getProperty("edx.test.classpath");
        assertNotNull(testClasspath, "Gradle must provide the test runtime classpath");
        var classpath = new ArrayList<String>();
        classpath.add(sdk.toString());
        for (String entry : testClasspath.split(Pattern.quote(File.pathSeparator))) {
            if (!Path.of(entry).getFileName().toString().startsWith("MultiRegionDX-API-")) {
                classpath.add(entry);
            }
        }
        var executable = Path.of(System.getProperty("java.home"), "bin",
                System.getProperty("os.name").startsWith("Windows") ? "java.exe" : "java");
        Path log = temporary.resolve("legacy-sdk.log");
        var process = new ProcessBuilder(executable.toString(), "-Xms16m", "-Xmx96m", "-cp",
                String.join(File.pathSeparator, classpath), RegionalLegacyLinkageProbe.class.getName(), sdk.toString())
                .redirectErrorStream(true).redirectOutput(log.toFile()).start();
        try {
            assertTrue(process.waitFor(45, TimeUnit.SECONDS), "Legacy SDK linkage probe timed out");
            String output = Files.readString(log);
            assertEquals(0, process.exitValue(), output);
            assertTrue(output.contains("Legacy regional linkage verified"), output);
        } finally {
            if (process.isAlive()) process.destroyForcibly().waitFor(5, TimeUnit.SECONDS);
        }
    }
}
