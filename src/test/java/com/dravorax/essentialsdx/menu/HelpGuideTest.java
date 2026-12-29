package com.dravorax.essentialsdx.menu;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

class HelpGuideTest {
    @Test
    void bundledPlayerGuideExplainsTravelAndOmitsTheStaffCatalog() throws Exception {
        var sender = mock(CommandSender.class);
        var config = bundled("modules/player/player-help-menu.yml");
        var available = Set.of("rtp", "tpa", "tpaccept", "tpdeny", "tpahere", "tpcancel");
        var topics = HelpGuide.topics(config, sender, available::contains);
        assertFalse(topics.stream().anyMatch(topic -> Set.of("admin", "staff", "moderation").contains(topic.id())));
        var travel = topics.stream().filter(topic -> topic.id().equals("travel")).findFirst().orElseThrow();
        assertTrue(travel.entries().stream().anyMatch(entry -> entry.command().equals("/rtp")
                && entry.lore().stream().anyMatch(line -> line.contains("choose a world or region"))));
        assertTrue(travel.entries().stream().anyMatch(entry -> entry.command().equals("/tpa Alex")
                && entry.lore().stream().anyMatch(line -> line.contains("Wait for them to accept"))));
        assertFalse(travel.entries().stream().anyMatch(entry -> entry.command().equals("/sethome base")));
    }

    @Test
    void customPluginCommandCanAppearWithoutBeingRegisteredByEssentialsDx() throws Exception {
        var sender = mock(CommandSender.class);
        var config = bundled("modules/player/player-help-menu.yml");
        String shop = "categories.economy.entries.shop.";
        assertFalse(HelpGuide.topics(config, sender, command -> false).stream().anyMatch(t -> t.id().equals("economy")));

        config.set(shop + "enabled", true);
        config.set(shop + "permission", "myshop.use");
        config.set(shop + "command", "myshop:shop featured");
        assertFalse(HelpGuide.topics(config, sender, command -> false).stream().anyMatch(t -> t.id().equals("economy")));

        when(sender.hasPermission("myshop.use")).thenReturn(true);
        var economy = HelpGuide.topics(config, sender, command -> false).stream()
                .filter(topic -> topic.id().equals("economy")).findFirst().orElseThrow();
        assertEquals(List.of("/myshop:shop featured"), economy.entries().stream().map(HelpGuide.Entry::command).toList());
        assertTrue(economy.entries().getFirst().lines().getFirst().contains("<command>"));
    }

    @Test
    void disabledTopicsAndUnavailableCommandLinesAreFilteredWithoutRemovingOrdinaryText() {
        var sender = mock(CommandSender.class);
        var config = new YamlConfiguration();
        config.set("categories.hidden.enabled", false);
        config.set("categories.hidden.entries.example.lore", List.of("Hidden"));
        config.set("categories.travel.entries.example.lore", List.of(
                "Try /essentialsdx:rtp", "Ask staff to run /sudo", "Read https://example.com/help for more"));
        config.set("categories.travel.entries.other.command", "/missing");
        config.set("categories.travel.entries.other.lore", List.of("Unavailable"));
        var visible = HelpGuide.topics(config, sender, "essentialsdx:rtp"::equals);
        assertEquals(List.of("travel"), visible.stream().map(HelpGuide.Topic::id).toList());
        assertEquals(1, visible.getFirst().entries().size());
        assertEquals(List.of("Try /essentialsdx:rtp", "Read https://example.com/help for more"),
                visible.getFirst().entries().getFirst().lore());
    }

    private static YamlConfiguration bundled(String resource) throws Exception {
        try (var input = HelpGuideTest.class.getClassLoader().getResourceAsStream(resource)) {
            assertNotNull(input);
            return YamlConfiguration.loadConfiguration(new InputStreamReader(input, StandardCharsets.UTF_8));
        }
    }
}
