package com.dravorax.essentialsdx.discord;

import static org.junit.jupiter.api.Assertions.*;

import java.net.URI;
import java.util.List;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

class DiscordSettingsTest {
    static final String WEBHOOK = "https://discord.com/api/webhooks/123456789/abcdefghijklmnopqrstuvwxyz0123456789";

    @Test void disabledDefaultsNeedNoCredentials() {
        final DiscordSettings settings = DiscordSettings.read(new YamlConfiguration());
        assertFalse(settings.enabled());
        assertFalse(settings.chat());
        assertNull(settings.endpoint());
    }

    @Test void acceptsOnlyCanonicalDiscordWebhookEndpoints() {
        assertEquals(URI.create(WEBHOOK + "?wait=true"), DiscordSettings.endpoint(WEBHOOK));
        assertEquals(URI.create(WEBHOOK.replace("/api/", "/api/v10/") + "?wait=true"),
                DiscordSettings.endpoint(WEBHOOK.replace("/api/", "/api/v10/")));
        for (final String candidate : List.of(WEBHOOK.replace("https:", "http:"),
                WEBHOOK.replace("discord.com", "localhost"), WEBHOOK.replace("discord.com", "discord.com.evil.invalid"),
                WEBHOOK.replace("discord.com", "discord.com@evil.invalid"), WEBHOOK + "?wait=false",
                WEBHOOK + "#fragment", WEBHOOK.replace("discord.com", "discord.com:443"),
                WEBHOOK.replace("/webhooks/", "/webhooks/../webhooks/"),
                WEBHOOK.replace("/webhooks/", "/webhooks/%2f"), "not a valid URI secret")) {
            final IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
                    () -> DiscordSettings.endpoint(candidate));
            assertFalse(exception.getMessage().contains(candidate));
            assertNull(exception.getCause());
        }
    }

    @Test void validatesLimitsAndRedactsErrorsAndRecordOutput() {
        final YamlConfiguration file = new YamlConfiguration();
        file.set("enabled", true);
        file.set("webhook-url", WEBHOOK);
        final DiscordSettings settings = DiscordSettings.read(file);
        assertFalse(settings.toString().contains(WEBHOOK));
        assertFalse(settings.toString().contains("abcdefghijklmnopqrstuvwxyz"));
        file.set("delivery.queue-capacity", 1001);
        file.set("delivery.minimum-interval-millis", 1);
        file.set("events.chat", "yes");
        assertEquals(3, DiscordSettings.validate(file).size());
        assertFalse(assertThrows(IllegalArgumentException.class, () -> DiscordSettings.read(file))
                .getMessage().contains("abcdefghijklmnopqrstuvwxyz"));
    }

    @Test void enabledWithoutAWebhookFailsClosed() {
        final YamlConfiguration file = new YamlConfiguration();
        file.set("enabled", true);
        assertEquals(1, DiscordSettings.validate(file).size());
        assertThrows(IllegalArgumentException.class, () -> DiscordSettings.read(file));
    }
}
