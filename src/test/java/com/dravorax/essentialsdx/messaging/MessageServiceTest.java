package com.dravorax.essentialsdx.messaging;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.settings.PlayerPreferences;
import com.dravorax.essentialsdx.settings.Preference;
import java.util.Map;
import java.util.UUID;
import net.kyori.adventure.platform.bukkit.BukkitAudiences;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.Test;

class MessageServiceTest {
    @Test void caseDeskTitlesRenderGradientsInsteadOfDisplayingLiteralMarkup() throws Exception {
        var configs = mock(ConfigurationManager.class); var appearance = new YamlConfiguration();
        appearance.set("typography.small-caps", false); when(configs.file(anyString())).thenReturn(appearance);
        final YamlConfiguration menu;
        try (var input = getClass().getClassLoader().getResourceAsStream("modules/moderation/case-menu.yml")) {
            assertNotNull(input); menu = YamlConfiguration.loadConfiguration(new java.io.InputStreamReader(input, java.nio.charset.StandardCharsets.UTF_8));
        }
        var plugin = mock(JavaPlugin.class);
        try (var factory = mockStatic(BukkitAudiences.class)) {
            factory.when(() -> BukkitAudiences.create(plugin)).thenReturn(mock(BukkitAudiences.class));
            try (var messages = new MessageService(plugin, configs)) {
                for (String key : java.util.List.of("title", "detail-title", "audit-title", "text-title", "review-title", "loading-title")) {
                    var component = messages.parse(menu.getString(key), Map.of("filter", "OPEN", "short_id", "12345678", "status", "OPEN", "page", 1, "pages", 3, "label", "Evidence"));
                    assertFalse(plain(component).contains("<"), () -> "Unresolved markup in " + key + ": " + plain(component));
                }
                String hostile = "<gradient:red:blue>literal evidence</gradient>";
                assertEquals(hostile, plain(messages.parse("<white><line></white>", Map.of("line", hostile))));
            }
        }
    }
    @Test void noneSoundAndGlobalMuteNeverReadOrSendPlayerSound() {
        var configs = mock(ConfigurationManager.class); var config = new YamlConfiguration();
        when(configs.file(anyString())).thenReturn(config); var plugin = mock(JavaPlugin.class);
        var player = mock(org.bukkit.entity.Player.class);
        try (var factory = mockStatic(BukkitAudiences.class)) {
            factory.when(() -> BukkitAudiences.create(plugin)).thenReturn(mock(BukkitAudiences.class));
            try (var messages = new MessageService(plugin, configs)) {
                for (String value : new String[]{null, "", "NONE", "none"}) messages.playSound(player, value, 1, 1);
                config.set("sounds.enabled", false);
                messages.playSound(player, "minecraft:block.note_block.chime", 1, 1);
                verifyNoInteractions(player);
            }
        }
    }
    @Test void playerSoundOptOutSkipsSoundAndPositionLookup() {
        var configs = mock(ConfigurationManager.class);
        when(configs.file(anyString())).thenReturn(new YamlConfiguration());
        var player = mock(Player.class);
        var id = UUID.randomUUID();
        when(player.getUniqueId()).thenReturn(id);
        var preference = mock(PlayerPreferences.class);
        when(preference.allows(id, Preference.SOUNDS)).thenReturn(false);
        var plugin = mock(JavaPlugin.class);
        var audiences = mock(BukkitAudiences.class);
        try (var factory = mockStatic(BukkitAudiences.class)) {
            factory.when(() -> BukkitAudiences.create(plugin)).thenReturn(audiences);
            try (var messages = new MessageService(plugin, configs)) {
                messages.preferences(preference);

                messages.playSound(player, "minecraft:block.note_block.chime", 1, 1);

                verify(preference).allows(id, Preference.SOUNDS);
                verify(player).getUniqueId();
                verifyNoMoreInteractions(player);
            }
        }
    }

    @Test void dynamicClickArgumentsResolveWithoutParsingPlayerMarkup() {
        var configs = mock(ConfigurationManager.class);
        when(configs.file(anyString())).thenReturn(new YamlConfiguration());
        var plugin = mock(JavaPlugin.class);
        try (var factory = mockStatic(BukkitAudiences.class)) {
            factory.when(() -> BukkitAudiences.create(plugin)).thenReturn(mock(BukkitAudiences.class));
            try (var messages = new MessageService(plugin, configs)) {
                var component = messages.parse("<click:run_command:'/tpaccept <player>'>Accept</click>", Map.of("player", "Alice"));
                assertEquals("/tpaccept Alice", click(component).value());
                var confirm = messages.parse("<click:run_command:'<command>'><lime>Confirm</lime></click>",
                        Map.of("command", "/pay Alice 100 confirm"));
                assertEquals("/pay Alice 100 confirm", click(confirm).value());
                String hostile = "<click:run_command:'/op bad'>x</click>";
                var safe = messages.parse("<gray><reason></gray>", Map.of("reason", hostile));
                assertEquals(hostile, plain(safe));
                assertNull(click(safe));
            }
        }
    }

    @Test void argumentSubstitutionIsLiteralAndNeverRecursive() {
        assertEquals("/msg <other> $1\\tail", MessageService.interpolateArgument("/msg <player> <message>",
                Map.of("player", "<other>", "other", "Evil", "message", "$1\\tail")));
    }

    private static ClickEvent click(Component component) {
        if (component.clickEvent() != null) return component.clickEvent();
        for (var child : component.children()) {
            var result = click(child);
            if (result != null) return result;
        }
        return null;
    }

    private static String plain(Component component) {
        String own = component instanceof net.kyori.adventure.text.TextComponent text ? text.content() : "";
        return own + component.children().stream().map(MessageServiceTest::plain)
                .collect(java.util.stream.Collectors.joining());
    }
}
