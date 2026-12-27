package com.dravorax.essentialsdx.discord;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import org.bukkit.configuration.file.FileConfiguration;

/** Validated outbound-only configuration. Error messages never contain webhook credentials. */
public record DiscordSettings(boolean enabled, URI endpoint, boolean chat, boolean join, boolean quit,
                              int queueCapacity, int minimumIntervalMillis, int requestTimeoutSeconds,
                              int maxRateLimitRetries, int maxAgeSeconds, String serverName,
                              String chatFormat, String joinFormat, String quitFormat) {
    public static final String FILE = "modules/discord/config.yml";
    public static final String RELAY_PERMISSION = "essentialsdx.discord.relay";

    public static List<String> validate(final FileConfiguration file) {
        final List<String> errors = new ArrayList<>();
        for (final String key : List.of("enabled", "events.chat", "events.join", "events.quit", "events.cases", "events.punishments")) {
            if (file.contains(key) && !file.isBoolean(key)) errors.add(FILE + " at " + key + ": expected true or false");
        }
        range(file, "delivery.queue-capacity", 1, 1000, errors);
        range(file, "delivery.minimum-interval-millis", 250, 60000, errors);
        range(file, "delivery.request-timeout-seconds", 1, 30, errors);
        range(file, "delivery.max-rate-limit-retries", 0, 3, errors);
        range(file, "delivery.max-age-seconds", 5, 3600, errors);
        range(file, "moderation-outbox.capacity", 1, 10000, errors);
        range(file, "moderation-outbox.retention-seconds", 60, 604800, errors);
        range(file, "moderation-outbox.max-attempts", 1, 100, errors);
        for (final String key : List.of("server-name", "formats.chat", "formats.join", "formats.quit")) {
            if (file.contains(key) && (!file.isString(key) || file.getString(key, "").length() > 1200))
                errors.add(FILE + " at " + key + ": expected text of at most 1200 characters");
        }
        if (file.contains("webhook-url") && !file.isString("webhook-url"))
            errors.add(FILE + " at webhook-url: expected a private Discord webhook URL");
        final String raw = file.getString("webhook-url", "").trim();
        if (file.getBoolean("enabled", false) || !raw.isEmpty()) {
            try { endpoint(raw); }
            catch (final IllegalArgumentException invalid) {
                errors.add(FILE + " at webhook-url: use https://discord.com/api/webhooks/ID/TOKEN (no query, port, or fragment)");
            }
        }
        return List.copyOf(errors);
    }

    public static DiscordSettings read(final FileConfiguration file) {
        final List<String> errors = validate(file);
        if (!errors.isEmpty()) throw new IllegalArgumentException(String.join("; ", errors));
        final boolean enabled = file.getBoolean("enabled", false);
        return new DiscordSettings(enabled, enabled ? endpoint(file.getString("webhook-url", "").trim()) : null,
                file.getBoolean("events.chat", false), file.getBoolean("events.join", false),
                file.getBoolean("events.quit", false), file.getInt("delivery.queue-capacity", 200),
                file.getInt("delivery.minimum-interval-millis", 1000), file.getInt("delivery.request-timeout-seconds", 5),
                file.getInt("delivery.max-rate-limit-retries", 2), file.getInt("delivery.max-age-seconds", 120),
                file.getString("server-name", "Minecraft"),
                file.getString("formats.chat", "**{server}** · **{player}** › {message}"),
                file.getString("formats.join", "🟢 **{player}** joined **{server}**."),
                file.getString("formats.quit", "🔴 **{player}** left **{server}**."));
    }

    static URI endpoint(final String value) {
        try {
            final URI uri = URI.create(value);
            if (!"https".equals(uri.getScheme()) || !"discord.com".equals(uri.getHost())
                    || uri.getRawUserInfo() != null || uri.getPort() != -1 || uri.getRawQuery() != null
                    || uri.getRawFragment() != null || uri.getRawPath() == null
                    || !uri.getRawPath().matches("/api(?:/v10)?/webhooks/[0-9]{1,20}/[A-Za-z0-9_-]{20,200}"))
                throw new IllegalArgumentException("Invalid Discord webhook endpoint");
            return URI.create(uri.toASCIIString() + "?wait=true");
        } catch (final IllegalArgumentException invalid) {
            // URI parser exceptions can include their input, which contains the secret token.
            throw new IllegalArgumentException("Invalid Discord webhook endpoint");
        }
    }

    private static void range(final FileConfiguration file, final String key, final int min, final int max,
                              final List<String> errors) {
        if (file.contains(key) && (!file.isInt(key) || file.getInt(key) < min || file.getInt(key) > max))
            errors.add(FILE + " at " + key + ": expected an integer from " + min + " to " + max);
    }

    /** Do not let a record's generated toString expose the URL in diagnostics. */
    @Override public String toString() { return "DiscordSettings[enabled=" + enabled + ", webhook=<redacted>]"; }
}
