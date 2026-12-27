package com.dravorax.essentialsdx.discord;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import org.bukkit.configuration.file.FileConfiguration;

/** Immutable commit-time consent. The outbox stores the route digest, never its credential. */
public record ModerationNoticePolicy(String route, boolean cases, boolean punishments,
                                    int capacity, int retentionSeconds, int maxAttempts, String serverName) {
    public static final ModerationNoticePolicy DISABLED = new ModerationNoticePolicy("", false, false, 1000, 86400, 12, "");

    public static ModerationNoticePolicy read(FileConfiguration file) {
        DiscordSettings settings = DiscordSettings.read(file);
        if (!settings.enabled()) return DISABLED;
        try {
            String route = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(settings.endpoint().toASCIIString().getBytes(StandardCharsets.UTF_8)));
            return new ModerationNoticePolicy(route, file.getBoolean("events.cases", false),
                    file.getBoolean("events.punishments", false), file.getInt("moderation-outbox.capacity", 1000),
                    file.getInt("moderation-outbox.retention-seconds", 86400),
                    file.getInt("moderation-outbox.max-attempts", 12), settings.serverName());
        } catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException("SHA-256 unavailable", impossible); }
    }

    public ModerationNoticePolicy {
        if (route == null || !route.isEmpty() && !route.matches("[0-9a-f]{64}")
                || capacity < 1 || capacity > 10000 || retentionSeconds < 60 || retentionSeconds > 604800
                || maxAttempts < 1 || maxAttempts > 100) throw new IllegalArgumentException("Invalid moderation outbox policy");
        if (serverName == null || serverName.length() > 1200) throw new IllegalArgumentException("Invalid server label");
    }
    public boolean accepts(boolean caseEvent) { return !route.isEmpty() && (caseEvent ? cases : punishments); }
}
