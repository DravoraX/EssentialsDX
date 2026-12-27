package com.dravorax.essentialsdx.diagnostics;

import java.util.Map;
import java.util.Set;

/** Strict allowlist, not a configuration dump with best-effort redaction. No upload is performed. */
public final class SupportReport {
    private static final Set<String> SAFE = Set.of("format", "java-major", "folia-scheduler", "economy-backend",
            "enabled-modules", "validation-warning-count", "pending-tasks", "async-tasks", "retained-chunks", "file-recovery-paused");
    private SupportReport() { }
    public static String render(Map<String, ?> values) {
        StringBuilder text = new StringBuilder("EssentialsDX support summary\n"
                + "Privacy: no configuration values, passwords, webhooks, addresses, player identities, coordinates or raw logs included.\n");
        values.entrySet().stream().filter(e -> SAFE.contains(e.getKey())).sorted(Map.Entry.comparingByKey()).forEach(e -> {
            Object value = e.getValue();
            // All accepted values are bounded scalars from internal counters/enums, never arbitrary strings.
            if (value instanceof Number || value instanceof Boolean)
                text.append(e.getKey()).append(": ").append(value).append('\n');
        });
        return text.toString();
    }
}
