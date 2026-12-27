package com.dravorax.essentialsdx.diagnostics;

import static org.junit.jupiter.api.Assertions.*;
import java.util.Map;
import org.junit.jupiter.api.Test;

class SupportReportTest {
    @Test void whitelistCannotLeakUnknownFieldsOrSecretStringsInKnownFields() {
        var report = SupportReport.render(Map.of("password", "supersecret", "webhook-url", "https://discord.com/api/webhooks/123/secret",
                "player-name", "PrivatePlayer", "java-major", 21, "folia-scheduler", true, "economy-backend", "postgres://user:secret@private"));
        assertFalse(report.contains("supersecret")); assertFalse(report.contains("PrivatePlayer"));
        assertFalse(report.contains("postgres://")); assertFalse(report.contains("discord.com"));
        assertTrue(report.contains("java-major: 21")); assertTrue(report.contains("folia-scheduler: true"));
    }
}
