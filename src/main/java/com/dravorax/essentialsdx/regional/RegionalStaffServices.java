package com.dravorax.essentialsdx.regional;

import com.dravora.multiregion.api.player.FencedPlayerWrite;
import com.dravorax.essentialsdx.command.CommandRegistry;
import com.dravorax.essentialsdx.command.StaffCommands;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.listener.StaffListener;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.module.ModuleManager.Module;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import com.dravorax.essentialsdx.user.UserStateService;
import java.util.List;
import java.util.UUID;
import java.util.function.Predicate;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.HandlerList;
import org.bukkit.plugin.Plugin;

/** Staff tools whose input, state and delivery stay on the current worker. */
final class RegionalStaffServices implements AutoCloseable {
    private final Plugin plugin;
    private final UserStateService users;
    private final RegionalPreferences ownership;
    private final StaffCommands staff;
    private final StaffListener listener;
    private volatile boolean closed;

    RegionalStaffServices(final Plugin plugin, final UserStateService users, final ConfigurationManager configs,
                          final PlatformScheduler scheduler, final MessageService messages,
                          final RegionalPreferences ownership) {
        this.plugin = plugin;
        this.users = users;
        this.ownership = ownership;
        staff = new StaffCommands(this::authority, users, configs, scheduler, messages);
        listener = new StaffListener(users, staff, configs, scheduler, messages);
    }

    void install(final CommandRegistry commands, Predicate<Player> travelRestricted) {
        commands.register("socialspy", "essentialsdx.command.socialspy", Module.STAFF, staff::socialSpy);
        commands.register("commandspy", "essentialsdx.command.commandspy", Module.STAFF, staff::commandSpy);
        commands.register("staffchat", "essentialsdx.command.staffchat", Module.STAFF, staff::staffChat,
                context -> context.arguments().length <= 1 ? List.of("on", "off") : List.of());
        commands.register("spectate", "essentialsdx.command.spectate", Module.STAFF,
                context -> staff.regionalSpectate(context, travelRestricted, this::sameManagedRegion),
                context -> context.sender() instanceof Player player && context.arguments().length <= 1
                        && authority(player.getUniqueId()) != null ? List.of("off") : List.of());
        commands.register("inspect", "essentialsdx.command.inspect", Module.STAFF, staff::inspect, context -> {
            final Player viewer = context.sender() instanceof Player player ? player : null;
            if (context.arguments().length > 1 || viewer != null && authority(viewer.getUniqueId()) == null) {
                return List.of();
            }
            return Bukkit.getOnlinePlayers().stream()
                    .filter(player -> authority(player.getUniqueId()) != null)
                    .filter(player -> viewer == null || viewer.canSee(player))
                    .map(Player::getName).sorted(String.CASE_INSENSITIVE_ORDER).toList();
        });
        Bukkit.getPluginManager().registerEvents(listener, plugin);
    }

    Object authority(final UUID player) {
        if (closed) return null;
        final var session = users.captureConversation(player, player).orElse(null);
        if (session == null) return null;
        final var write = ownership.authority(player).orElse(null);
        if (write == null || closed || !users.conversationCurrent(session)) return null;
        // A transfer rollback can restore the same lease. The worker session is renewed separately.
        return new LocalAuthority(write, session.senderSession());
    }

    private boolean sameManagedRegion(UUID viewer, UUID target) {
        var origin = ownership.authority(viewer).orElse(null);
        return origin != null && ownership.authority(target).filter(destination ->
                destination.regionId().equals(origin.regionId())).isPresent();
    }

    boolean cameraActive(UUID viewer) { return staff.regionalCameraActive(viewer); }

    @Override
    public void close() {
        if (closed) return;
        closed = true;
        HandlerList.unregisterAll(listener);
    }

    private record LocalAuthority(FencedPlayerWrite write, Object workerSession) { }
}
