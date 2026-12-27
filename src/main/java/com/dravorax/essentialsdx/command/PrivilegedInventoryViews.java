package com.dravorax.essentialsdx.command;

import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import java.util.function.Supplier;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;

/** Native live views recheck both player leases and permissions before each inventory gesture. */
public final class PrivilegedInventoryViews implements Listener, AutoCloseable {
    private static final Object UNRESTRICTED = new Object();
    private record Authority(Object viewer, Object target) { }
    private record Session(Player viewer, Player target, Inventory inventory, String command,
                           Authority authority, AtomicBoolean revoked, AtomicBoolean closing) { }
    private final Map<UUID, Session> sessions = new ConcurrentHashMap<>();
    private final ConfigurationManager configs;
    private final PlatformScheduler scheduler;
    private final MessageService messages;
    private final Function<Player, ?> playerAuthority;
    private final boolean protectSelfViews;
    private Runnable cancel = () -> { };
    private volatile boolean closed;

    PrivilegedInventoryViews(ConfigurationManager configs, PlatformScheduler scheduler, MessageService messages) {
        this(configs, scheduler, messages, player -> UNRESTRICTED, false);
    }

    PrivilegedInventoryViews(ConfigurationManager configs, PlatformScheduler scheduler, MessageService messages,
                             Function<Player, ?> playerAuthority) {
        this(configs, scheduler, messages, playerAuthority, true);
    }

    private PrivilegedInventoryViews(ConfigurationManager configs, PlatformScheduler scheduler,
                                     MessageService messages, Function<Player, ?> playerAuthority,
                                     boolean protectSelfViews) {
        this.configs = configs;
        this.scheduler = scheduler;
        this.messages = messages;
        this.playerAuthority = Objects.requireNonNull(playerAuthority, "playerAuthority");
        this.protectSelfViews = protectSelfViews;
    }

    public void start() {
        if (scheduler.isFolia() && !protectSelfViews) return;
        cancel = scheduler.runGlobalAtFixedRate(this::sweep, 20, 20);
    }

    void open(Player viewer, Player target, Inventory inventory, String command) {
        open(viewer, target, () -> inventory, command);
    }

    void open(Player viewer, Player target, Supplier<Inventory> source, String command) {
        if (!allowed(viewer, target, command)) { messages.send(viewer, "error.no-permission"); return; }
        var authority = authority(viewer, target);
        if (authority == null) { messages.send(viewer, "error.action-recheck"); return; }
        Inventory inventory = source.get();
        if (!authority.equals(authority(viewer, target))) { messages.send(viewer, "error.action-recheck"); return; }
        // Register after native open/close events; a cancelled open must not retain a session.
        com.dravorax.essentialsdx.menu.MenuPresentation.openItemMenu(messages, viewer, inventory);
        if ((protectSelfViews || !viewer.getUniqueId().equals(target.getUniqueId()))
                && viewer.getOpenInventory().getTopInventory() == inventory) {
            var session = new Session(viewer, target, inventory, command, authority, new AtomicBoolean(), new AtomicBoolean());
            sessions.put(viewer.getUniqueId(), session);
            if (!authority.equals(authority(viewer, target))) revoke(session, true);
        }
    }

    private boolean allowed(Player viewer, Player target, String command) {
        // Never touch a foreign Folia entity's mutable data.
        if (closed || (scheduler.isFolia() && viewer != target)) return false;
        var file = configs.file("modules/utility/config.yml");
        return viewer.isOnline() && target.isOnline()
                && file.getBoolean("enabled", true) && file.getBoolean("commands." + command, true)
                && TargetPermissions.allowed(viewer, target, command);
    }

    private Authority authority(Player viewer, Player target) {
        Object viewerAuthority = playerAuthority.apply(viewer);
        if (viewerAuthority == null) return null;
        Object targetAuthority = viewer == target ? viewerAuthority : playerAuthority.apply(target);
        return targetAuthority == null ? null : new Authority(viewerAuthority, targetAuthority);
    }

    private boolean check(Player viewer, Inventory top) {
        Session session = sessions.get(viewer.getUniqueId());
        if (session == null || session.inventory != top) return true;
        if (session.viewer != viewer) return false;
        if (!session.revoked.get() && allowed(viewer, session.target, session.command)
                && session.authority.equals(authority(viewer, session.target))) return !session.revoked.get();
        revoke(session, true);
        return false;
    }

    private void revoke(Session session, boolean notify) {
        // Keep the denied view tracked even when the first owner-scheduled close is rejected.
        session.revoked.set(true);
        if (!session.closing.compareAndSet(false, true)) return;
        scheduler.runLaterEntity(session.viewer, () -> {
            try { closeView(session, notify); }
            finally { session.closing.set(false); }
        }, () -> session.closing.set(false), 1);
    }

    private void closeView(Session session, boolean notify) {
        if (sessions.get(session.viewer.getUniqueId()) != session) return;
        if (session.viewer.isOnline() && session.viewer.getOpenInventory().getTopInventory() == session.inventory) {
            session.viewer.closeInventory();
            if (notify && !closed) messages.send(session.viewer, "error.no-permission");
        }
        sessions.remove(session.viewer.getUniqueId(), session);
    }

    /** May run off-thread during transfer capture. Retirement becomes visible before the close is scheduled. */
    public void retire(UUID player) {
        sessions.values().forEach(session -> {
            if (session.viewer.getUniqueId().equals(player) || session.target.getUniqueId().equals(player)) {
                revoke(session, false);
            }
        });
    }
    @EventHandler(priority = EventPriority.HIGHEST)
    public void click(InventoryClickEvent event) {
        if (event.getWhoClicked() instanceof Player player && !check(player, event.getView().getTopInventory()))
            event.setCancelled(true); // Includes bottom-inventory shift, number-key, collect and drop gestures.
    }
    @EventHandler(priority = EventPriority.HIGHEST)
    public void drag(InventoryDragEvent event) {
        if (event.getWhoClicked() instanceof Player player && !check(player, event.getView().getTopInventory()))
            event.setCancelled(true);
    }
    @EventHandler public void closed(InventoryCloseEvent event) {
        sessions.computeIfPresent(event.getPlayer().getUniqueId(), (id, session) ->
                session.viewer == event.getPlayer() && session.inventory == event.getInventory() ? null : session);
    }
    @EventHandler public void quit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        sessions.computeIfPresent(player.getUniqueId(), (id, session) -> session.viewer == player ? null : session);
        sessions.values().forEach(session -> {
            if (session.target == player) revoke(session, false);
        });
    }

    private void sweep() {
        sessions.values().forEach(session -> {
            if (scheduler.isFolia()) {
                scheduler.runEntity(session.viewer, () -> sweep(session), () -> { });
            } else {
                sweep(session);
            }
        });
    }

    private void sweep(Session session) {
        if (!session.viewer.isOnline() || session.viewer.getOpenInventory().getTopInventory() != session.inventory)
            sessions.remove(session.viewer.getUniqueId(), session);
        else if (sessions.get(session.viewer.getUniqueId()) == session) check(session.viewer, session.inventory);
    }

    @Override public void close() {
        closed = true;
        if (cancel != null) cancel.run();
        sessions.values().forEach(session -> {
            if (scheduler.isFolia()) revoke(session, false);
            else closeView(session, false);
        });
    }
}
