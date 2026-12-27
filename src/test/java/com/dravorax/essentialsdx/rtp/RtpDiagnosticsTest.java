package com.dravorax.essentialsdx.rtp;

import static org.junit.jupiter.api.Assertions.*;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

class RtpDiagnosticsTest {
    @Test void missingWorldExplainsExactKeyWithoutTouchingChunks() {
        var config = new YamlConfiguration(); var worlds = new YamlConfiguration();
        worlds.set("destinations.nether.world", "missing");
        var findings = RtpDiagnostics.inspect(config, worlds, "nether", null);
        assertTrue(findings.stream().anyMatch(f -> f.status().equals("BLOCKED") && f.remedy().contains("destinations.nether.world")));
    }
    @Test void rejectsBorderAndHeightMismatchAndExplainsBoth() {
        var config = new YamlConfiguration(); var worlds = new YamlConfiguration();
        worlds.set("destinations.nether.minimum-y", 300); worlds.set("destinations.nether.maximum-y", 310);
        var findings = RtpDiagnostics.inspect(config, worlds, "nether", new RtpDiagnostics.WorldInfo(0, 256, 100, 0, 0, "NETHER"));
        assertEquals(1, findings.stream().filter(f -> f.status().equals("BLOCKED")).count());
        assertTrue(findings.stream().anyMatch(f -> f.status().equals("REVIEW") && f.problem().contains("clamps")));
        assertTrue(findings.stream().anyMatch(f -> f.remedy().contains("maximum-radius")));
        assertTrue(findings.stream().anyMatch(f -> f.remedy().contains("minimum-y")));
    }
    @Test void validMetadataIsNotMisrepresentedAsTerrainCertification() {
        var config = new YamlConfiguration(); var worlds = new YamlConfiguration();
        worlds.set("destinations.end.world", "world_the_end");
        var findings = RtpDiagnostics.inspect(config, worlds, "end", new RtpDiagnostics.WorldInfo(0, 256, 10000, 0, 0, "THE_END"));
        assertFalse(findings.stream().anyMatch(f -> f.status().equals("BLOCKED")));
        assertTrue(findings.stream().anyMatch(f -> f.problem().contains("not proved")));
    }
}
