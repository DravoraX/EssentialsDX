package com.dravorax.essentialsdx.discord;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class DiscordTextTest {
    @Test void tokensAreSinglePassAndPlayerMarkdownIsEscaped() {
        final String value = DiscordText.format("**{player}**: {message}", "server", "Alex",
                "{player} **fake** <@123> @everyone\n§cRed");
        assertTrue(value.startsWith("**Alex**:"));
        assertTrue(value.contains("\\{player\\}"));
        assertTrue(value.contains("\\*\\*fake\\*\\*"));
        assertTrue(value.contains("@\u200beveryone"));
        assertFalse(value.contains("§"));
        assertFalse(value.contains("\n"));
    }

    @Test void jsonEscapesAllControlCharactersAndDisablesMentionsAndEmbeds() {
        final String payload = DiscordText.payload("a\"b\\c\n\r\t\u0000 @everyone");
        assertTrue(payload.startsWith("{\"content\":\"a\\\"b\\\\c\\n\\r\\t  @everyone\""));
        assertTrue(payload.contains("\"allowed_mentions\":{\"parse\":[],\"users\":[],\"roles\":[],\"replied_user\":false}"));
        assertTrue(payload.endsWith("\"flags\":4}"));
    }

    @Test void boundedContentPreservesSurrogatePairs() {
        final String value = DiscordText.format("{message}", "S", "P", "x".repeat(1000) + "😀".repeat(400));
        assertTrue(value.length() <= 2000);
        assertFalse(Character.isHighSurrogate(value.charAt(value.length() - 1)));
        assertEquals("x".repeat(1999), DiscordText.truncate("x".repeat(1999) + "😀", 2000));
        assertFalse(DiscordText.payload("broken\uD800").contains("\uD800"));
    }
}
