package com.dravorax.essentialsdx.teleport;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;

class TeleportPresentationTest {
    @Test void defaultsAreFiveSecondsAndTitle() {
        var configs = mock(ConfigurationManager.class);
        when(configs.file(anyString())).thenReturn(new YamlConfiguration());
        var settings = TeleportPresentation.resolve(configs, "home");
        assertEquals(5, settings.delay()); assertEquals(TeleportPresentation.Display.TITLE, settings.display());
    }

    @Test void everyFeatureCanOverrideDelayAndDisplayWhileInheritingText() {
        for (String reason : java.util.List.of("home", "warp", "spawn", "rtp", "hub", "top", "jump", "tpa", "tpahere", "back")) {
            var configs = mock(ConfigurationManager.class); var global = new YamlConfiguration(); var local = new YamlConfiguration();
            global.set("delay-seconds", 7); global.set("countdown.title", "Unique <seconds>");
            String module = switch(reason) {
                case "home" -> "homes"; case "warp" -> "warps"; case "top", "jump" -> "utility";
                case "tpa", "tpahere", "back" -> "teleport"; default -> reason;
            };
            boolean shared = module.equals("teleport");
            String prefix = shared ? (reason.equals("tpahere") ? "tpa" : reason) + ".teleport" : "teleport";
            var target = shared ? global : local;
            target.set(prefix + ".delay-seconds", 2); target.set(prefix + ".countdown-display", "ACTION_BAR");
            when(configs.file("modules/" + module + "/config.yml")).thenReturn(target);
            when(configs.file("modules/teleport/config.yml")).thenReturn(global);
            var settings = TeleportPresentation.resolve(configs, reason);
            assertEquals(2, settings.delay(), reason); assertEquals(TeleportPresentation.Display.ACTION_BAR, settings.display());
            assertEquals("Unique <seconds>", settings.title());
            target.set(prefix + ".delay-seconds", -1); target.set(prefix + ".countdown-display", "INHERIT");
            assertEquals(7, TeleportPresentation.resolve(configs, reason).delay());
            assertEquals(2, settings.delay(), "Running operation keeps its snapshot");
        }
    }

    @Test void silentDisplayAndSoundOffDoNotSendAnything() {
        var settings = new TeleportPresentation(5, TeleportPresentation.Display.NONE, "", "", "", "", false);
        var player = mock(Player.class); var messages = mock(MessageService.class);
        settings.show(player, messages, "rtp", 5); settings.clear(player, messages);
        verifyNoInteractions(player, messages);
    }

    private static String anyString() { return org.mockito.ArgumentMatchers.anyString(); }
}
