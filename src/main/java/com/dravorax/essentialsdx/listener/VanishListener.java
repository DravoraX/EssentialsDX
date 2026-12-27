package com.dravorax.essentialsdx.listener;

import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import com.dravorax.essentialsdx.user.UserStateService;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;

public final class VanishListener implements Listener, AutoCloseable {
    private final UserStateService users;
    private final ConfigurationManager configurations;
    private final PlatformScheduler scheduler;
    private final MessageService messages;
    private final Runnable cancelIndicator;
    private org.bukkit.plugin.Plugin plugin;
    private final java.util.Set<java.util.UUID> cleaning = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private long nextParticles;
    private final java.util.Set<java.util.UUID> refreshing = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private final java.util.concurrent.ConcurrentHashMap<java.util.UUID, VisibilityPolicy> viewerPolicies = new java.util.concurrent.ConcurrentHashMap<>();
    private volatile boolean closed;
    private record VisibilityPolicy(boolean bypass, boolean hide) { }

    public VanishListener(final UserStateService users, final ConfigurationManager configurations,
                          final PlatformScheduler scheduler, final MessageService messages, org.bukkit.plugin.Plugin plugin) {
        this(users, configurations, scheduler, messages); this.plugin = plugin;
    }

    public VanishListener(final UserStateService users, final ConfigurationManager configurations,
                          final PlatformScheduler scheduler, final MessageService messages) {
        this.users = users;
        this.configurations = configurations;
        this.scheduler = scheduler;
        this.messages = messages;
        final long period = Math.min(20L, Math.max(5L, configurations.file("modules/vanish/config.yml")
                .getLong("particles.interval-ticks", 20L)));
        this.cancelIndicator = scheduler.runGlobalAtFixedRate(this::indicatorTick, period, period);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onInteract(final PlayerInteractEvent event) {
        if (prevented(event.getPlayer())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onInteractEntity(final PlayerInteractEntityEvent event) {
        if (prevented(event.getPlayer())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPickup(final EntityPickupItemEvent event) {
        if (event.getEntity() instanceof Player player && prevented(player)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onDrop(final PlayerDropItemEvent event) {
        if (prevented(event.getPlayer())) {
            event.setCancelled(true);
        }
    }

    private boolean prevented(final Player player) {
        return configurations.file("modules/vanish/config.yml").getBoolean("prevent-interaction", true)
                && users.vanishProtected(player.getUniqueId());
    }

    private void indicatorTick() {
        if (closed) return;
        boolean disabled = !configurations.file("modules/vanish/config.yml").getBoolean("enabled", true);
        var retiring = new java.util.HashSet<>(users.retiringVanishPlayers());
        if (disabled) retiring.addAll(users.vanishedPlayers());
            for (var id : retiring) {
                if (!cleaning.add(id)) continue;
                Player player = Bukkit.getPlayer(id);
                if (player == null) {
                    var token = users.retireVanish(id); users.revealOnNextJoin(id);
                    users.finishVanishRetirement(id, token); cleaning.remove(id);
                }
                else scheduler.runEntity(player, () -> retire(player), () -> cleaning.remove(id));
            }
        if (disabled) { viewerPolicies.clear(); return; }
        reconcileViewers();
        long now = System.nanoTime();
        final boolean particlesDue = nextParticles == 0 || now - nextParticles >= 0;
        if (particlesDue) nextParticles = now + Math.max(5L, Math.min(86400L, configurations.file("modules/vanish/config.yml")
                .getLong("particles.interval-ticks", 20L))) * 50_000_000L;
        for (final java.util.UUID id : users.vanishedPlayers()) {
            final Player player = Bukkit.getPlayer(id);
            if (player == null) {
                continue;
            }
            scheduler.runEntity(player, () -> {
                if (!users.vanished(id) || !configurations.file("modules/vanish/config.yml").getBoolean("enabled", true)) return;
                if (configurations.file("modules/vanish/config.yml")
                        .getBoolean("indicator-actionbar", true)) {
                    messages.actionBar(player, configurations.file("modules/vanish/config.yml")
                            .getString("indicator-text", "<red>Vᴀɴɪsʜᴇᴅ</red>"));
                }
                if (particlesDue && configurations.file("modules/vanish/config.yml").getBoolean("particles.enabled", false)) {
                    try {
                        final org.bukkit.Particle particle = org.bukkit.Particle.valueOf(configurations
                                .file("modules/vanish/config.yml").getString("particles.type", "END_ROD"));
                        player.spawnParticle(particle, player.getLocation().add(0, 1, 0), 2,
                                0.25, 0.5, 0.25, 0.01);
                    } catch (final IllegalArgumentException ignored) {
                        // Invalid optional particle names simply suppress the effect.
                    }
                }
            }, () -> { });
        }
    }

    /** One coalesced task and steady-state permission check per online viewer.
     * Provider calls and native visibility changes must run on the VIEWER's Folia owner.
     * Only a changed policy fans out over the current vanished set; toggle/join paths
     * still refresh immediately. Offline identities are never retained as a cache.
     */
    private void reconcileViewers() {
        if (plugin == null || users.vanishedPlayers().isEmpty()) { viewerPolicies.clear(); return; }
        var online = new java.util.HashSet<java.util.UUID>();
        for (Player viewer : Bukkit.getOnlinePlayers()) {
            var id = viewer.getUniqueId(); online.add(id);
            if (!refreshing.add(id)) continue;
            scheduler.runEntity(viewer, () -> {
                try {
                    if (closed || !viewer.isOnline() || Bukkit.getPlayer(id) != viewer) return;
                    var config = configurations.file("modules/vanish/config.yml");
                    if (!config.getBoolean("enabled", true)) return;
                    var policy = new VisibilityPolicy(viewer.hasPermission("essentialsdx.vanish.see"),
                            config.getBoolean("hide-from-tab-and-player-list", true));
                    if (policy.equals(viewerPolicies.get(id))) return;
                    for (var targetId : users.vanishedPlayers()) {
                        Player target = Bukkit.getPlayer(targetId);
                        if (target != null && target != viewer)
                            com.dravorax.essentialsdx.user.VanishVisibility.refresh(plugin, viewer, target, users, configurations);
                    }
                    viewerPolicies.put(id, policy); // Publish only after every native update succeeded.
                } finally { refreshing.remove(id); }
            }, () -> refreshing.remove(id));
        }
        viewerPolicies.keySet().retainAll(online);
    }

    private void retire(Player player) {
        var id = player.getUniqueId();
        if (configurations.file("modules/vanish/config.yml").getBoolean("enabled", true) && !users.retiringVanishPlayers().contains(id)) {
            cleaning.remove(id); return;
        }
        var token = users.retireVanish(id);
        var completions = new java.util.ArrayList<java.util.concurrent.CompletableFuture<Void>>();
        for (Player viewer : Bukkit.getOnlinePlayers()) {
            var completion = new java.util.concurrent.CompletableFuture<Void>(); completions.add(completion);
            scheduler.runEntity(viewer, () -> {
                try {
                    if (plugin != null) com.dravorax.essentialsdx.user.VanishVisibility.refresh(plugin, viewer, player, users, configurations);
                    completion.complete(null);
                } catch (RuntimeException failure) { completion.completeExceptionally(failure); }
            }, () -> completion.completeExceptionally(new java.util.concurrent.CancellationException("Viewer reveal was not executed")));
        }
        java.util.concurrent.CompletableFuture.allOf(completions.toArray(java.util.concurrent.CompletableFuture[]::new))
                .whenComplete((ignored, failure) -> {
                    if (failure == null) users.finishVanishRetirement(id, token);
                    // Failed reveals retain protection and are retried by the existing timer.
                    cleaning.remove(id);
                });
    }

    @Override
    public void close() {
        closed = true;
        cancelIndicator.run();
        viewerPolicies.clear();
        refreshing.clear();
    }
}
