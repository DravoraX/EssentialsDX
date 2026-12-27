package com.dravorax.essentialsdx.teleport;

import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import java.util.Locale;
import java.util.Map;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;

/** Immutable settings per operation: a reload cannot change a countdown halfway through. */
record TeleportPresentation(int delay, Display display, String title, String subtitle,
                            String actionBar, String chat, boolean sound) {
    enum Display { TITLE, ACTION_BAR, CHAT, NONE }

    static TeleportPresentation resolve(ConfigurationManager configs, String reason) {
        var global = configs.file("modules/teleport/config.yml");
        String module = switch (reason) {
            case "home" -> "homes";
            case "warp" -> "warps";
            case "spawn", "first-spawn" -> "spawn";
            case "rtp" -> "rtp";
            case "hub" -> "hub";
            case "top", "jump" -> "utility";
            default -> "teleport";
        };
        String path = module.equals("teleport") ? (reason.equals("tpahere") ? "tpa" : reason) + ".teleport" : "teleport";
        ConfigurationSection local = configs.file("modules/" + module + "/config.yml").getConfigurationSection(path);
        int override = local == null ? -1 : local.getInt("delay-seconds", -1);
        int delay = Math.max(0, Math.min(300, override < 0 ? global.getInt("delay-seconds", 5) : override));
        String display = local == null ? "INHERIT" : local.getString("countdown-display", "INHERIT");
        if (display.equalsIgnoreCase("INHERIT")) display = global.getString("countdown.display", "TITLE");
        Display mode;
        try { mode = Display.valueOf(display.toUpperCase(Locale.ROOT)); }
        catch (IllegalArgumentException failure) { mode = Display.TITLE; }
        return new TeleportPresentation(delay, mode,
                global.getString("countdown.title", "<orange><bold>ᴛᴇʟᴇᴘᴏʀᴛɪɴɢ</bold></orange> <lime><seconds></lime>"),
                global.getString("countdown.subtitle", "<muted>Stand still • Your journey starts soon</muted>"),
                global.getString("countdown.action-bar", "<orange>Teleporting in</orange> <lime><seconds>s</lime> <muted>• Stand still</muted>"),
                global.getString("countdown.chat", "<orange>Teleporting in</orange> <lime><seconds>s</lime><muted>. Stand still.</muted>"),
                global.getBoolean("countdown.sound", true));
    }

    void show(Player player, MessageService messages, String reason, int seconds) {
        var values = Map.<String, Object>of("seconds", seconds, "reason", reason);
        switch (display) {
            case TITLE -> player.sendTitle(messages.legacy(title, values), messages.legacy(subtitle, values), 0, 25, 5);
            case ACTION_BAR -> messages.actionBar(player, actionBar, values);
            case CHAT -> messages.sendRaw(player, chat, values);
            case NONE -> { }
        }
        if (sound) messages.sound(player, "teleport-countdown", .45f, 1.5f);
    }

    void clear(Player player, MessageService messages) {
        if (display == Display.TITLE) player.resetTitle();
        else if (display == Display.ACTION_BAR) messages.actionBar(player, "");
    }
}
