package com.dravorax.essentialsdx.module;

import com.dravorax.essentialsdx.config.ConfigurationManager;
import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;

public final class ModuleManager {
    public enum Module {
        TELEPORT("modules/teleport/config.yml"),
        RTP("modules/rtp/config.yml"),
        HOMES("modules/homes/config.yml"),
        WARPS("modules/warps/config.yml"),
        SPAWN("modules/spawn/config.yml"),
        MESSAGING("modules/messaging/config.yml"),
        UTILITY("modules/utility/config.yml"),
        WORKSTATIONS("modules/workstations/config.yml"),
        ITEMS("modules/items/config.yml"),
        KITS("modules/kits/config.yml"),
        SIGNS("modules/signs/config.yml"),
        DISCORD("modules/discord/config.yml"),
        ECONOMY("modules/economy/config.yml"),
        WORTH("modules/worth/config.yml"),
        TRADE("modules/trade/config.yml"),
        INVENTORY_RESTORE("modules/inventoryrestore/config.yml"),
        MODERATION("modules/moderation/config.yml"),
        STAFF("modules/staff/config.yml"),
        VANISH("modules/vanish/config.yml"),
        PLAYER("modules/player/config.yml"),
        STATS("modules/stats/config.yml"),
        LEADERBOARDS("modules/leaderboards/config.yml"),
        SETTINGS("modules/settings/config.yml"),
        NICKNAMES("modules/nicknames/config.yml"),
        AFK("modules/afk/config.yml"),
        JOIN_QUIT("modules/joinquit/config.yml"),
        ANNOUNCEMENTS("modules/announcements/config.yml"),
        COUNTDOWN("modules/countdown/config.yml"),
        TIME("modules/time/config.yml"),
        MULTIREGION("modules/multiregion/config.yml"),
        HUB("modules/hub/config.yml"),
        NETWORK("modules/network/config.yml"),
        ANTI_ABUSE("modules/antiabuse/config.yml"),
        MAINTENANCE("modules/maintenance/config.yml"),
        IP_BANS("modules/ipbans/config.yml");

        private final String configurationFile;

        Module(final String configurationFile) {
            this.configurationFile = configurationFile;
        }

        public String configurationFile() {
            return configurationFile;
        }
    }

    private final ConfigurationManager configurations;
    private volatile Map<Module, Boolean> states = Map.of();

    public ModuleManager(final ConfigurationManager configurations) {
        this.configurations = Objects.requireNonNull(configurations, "configurations");
    }

    public synchronized void reload() {
        final Map<Module, Boolean> next = new EnumMap<>(Module.class);
        for (final Module module : Module.values()) {
            next.put(module, configurations.file(module.configurationFile).getBoolean("enabled", true));
        }
        states = Collections.unmodifiableMap(next);
    }

    public boolean enabled(final Module module) {
        // Configuration publishes atomically; do not use the separately refreshed diagnostics
        // cache for authorization during the interval between publish and module refresh.
        return configurations.file(module.configurationFile).getBoolean("enabled", true);
    }

    public Map<Module, Boolean> states() {
        return states;
    }

    public boolean commandEnabled(final Module module, final String command) {
        final var file=configurations.file(module.configurationFile());
        return file.getBoolean("enabled",true)&&file.getBoolean("commands."+command.toLowerCase(java.util.Locale.ROOT),true);
    }

    public boolean commandConfigured(final Module module, final String command) {
        return configurations.file(module.configurationFile()).getBoolean("commands." + command.toLowerCase(java.util.Locale.ROOT), true);
    }
}
