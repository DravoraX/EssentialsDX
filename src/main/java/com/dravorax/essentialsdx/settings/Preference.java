package com.dravorax.essentialsdx.settings;

import java.util.Locale;
import org.bukkit.Material;

public enum Preference {
    CHAT(Group.CHAT, Material.WRITABLE_BOOK, "Public chat", "Show public player messages.", true),
    ANNOUNCEMENTS(Group.NOTIFICATIONS, Material.BELL, "Announcements", "Show optional EssentialsDX broadcasts.", true),
    PAYMENT_NOTICES(Group.NOTIFICATIONS, Material.GOLD_NUGGET, "Payment alerts", "Show a message when an EssentialsDX payment arrives.", true),
    PAYMENTS(Group.PRIVACY, Material.GOLD_INGOT, "Incoming payments", "Allow players to send you money with /pay.", true),
    MESSAGES(Group.PRIVACY, Material.PAPER, "Private messages", "Allow EssentialsDX private messages and replies.", true),
    REQUESTS(Group.PRIVACY, Material.ENDER_PEARL, "Teleport requests", "Allow incoming EssentialsDX teleport requests.", true),
    SOUNDS(Group.VISUALS, Material.NOTE_BLOCK, "Plugin sounds", "Play EssentialsDX feedback sounds.", true),
    ACTION_BARS(Group.VISUALS, Material.TORCH, "Action bars", "Show EssentialsDX action bar messages.", true),
    MOB_SPAWNS(Group.WORLD, Material.ZOMBIE_HEAD, "Nearby hostile spawns", "Allow natural hostile spawns near you in eligible areas.", true),
    SCOREBOARD(Group.SCOREBOARD, Material.OAK_SIGN, "Show sidebar", "Show the EssentialsDX sidebar.", false);

    public enum Group {
        CHAT(Material.WRITABLE_BOOK), NOTIFICATIONS(Material.BELL), PRIVACY(Material.SHIELD),
        VISUALS(Material.SPYGLASS), WORLD(Material.GRASS_BLOCK), SCOREBOARD(Material.OAK_SIGN);

        public final Material icon;
        Group(Material icon) { this.icon = icon; }
        public String key() { return name().toLowerCase(Locale.ROOT); }
    }

    public final Group group;
    public final Material icon;
    public final String label;
    public final String detail;
    public final boolean defaultOn;

    Preference(Group group, Material icon, String label, String detail, boolean defaultOn) {
        this.group = group;
        this.icon = icon;
        this.label = label;
        this.detail = detail;
        this.defaultOn = defaultOn;
    }

    public String key() { return name().toLowerCase(Locale.ROOT).replace('_', '-'); }
}
