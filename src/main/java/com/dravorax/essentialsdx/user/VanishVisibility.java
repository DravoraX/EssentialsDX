package com.dravorax.essentialsdx.user;

import com.dravorax.essentialsdx.config.ConfigurationManager;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

/** Must run on the viewer's owner; callbacks consult live state, never a captured toggle. */
public final class VanishVisibility {
    private VanishVisibility() { }
    public static void refresh(Plugin plugin, Player viewer, Player target, UserStateService users,
                               ConfigurationManager configs) {
        boolean hide = users.vanished(target.getUniqueId()) && (configs == null || configs.file("modules/vanish/config.yml")
                .getBoolean("hide-from-tab-and-player-list", true));
        if (hide && !viewer.hasPermission("essentialsdx.vanish.see")) viewer.hidePlayer(plugin, target);
        else viewer.showPlayer(plugin, target);
    }
}
