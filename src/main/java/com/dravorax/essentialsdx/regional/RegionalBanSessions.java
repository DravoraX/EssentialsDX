package com.dravorax.essentialsdx.regional;

import com.dravora.multiregion.api.player.FencedPlayerWrite;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.moderation.DurationParser;
import com.dravorax.essentialsdx.moderation.ModerationDeniedException;
import com.dravorax.essentialsdx.moderation.PunishmentPolicy;
import com.dravorax.essentialsdx.moderation.PunishmentRecord;
import com.dravorax.essentialsdx.moderation.PunishmentType;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.logging.Logger;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.plugin.Plugin;

/** Finishes verified transfers before rejecting a banned account on its new owner. */
@SuppressWarnings("deprecation")
final class RegionalBanSessions implements Listener, RegionalPunishmentCommands.Backend, AutoCloseable {
    private static final String CONFIG = "modules/moderation/config.yml";
    private static final UUID CONSOLE = new UUID(0, 0);
    private final ConfigurationManager configs;
    private final PlatformScheduler scheduler;
    private final MessageService messages;
    private final RegionalBanStore store;
    private final RegionalProfileStore profiles;
    private final RegionalPreferences ownership;
    private final PlayerWriteQueue writes;
    private final Logger logger;
    private final RegionalIpBanAccess ipBans;
    private final ConcurrentHashMap<UUID, Admission> admissions = new ConcurrentHashMap<>();
    private volatile boolean closed;

    RegionalBanSessions(ConfigurationManager configs, PlatformScheduler scheduler, MessageService messages,
                        RegionalBanStore store, RegionalProfileStore profiles, RegionalPreferences ownership,
                        PlayerWriteQueue writes, Logger logger) {
        this(configs, scheduler, messages, store, profiles, ownership, writes, logger, null);
    }

    RegionalBanSessions(ConfigurationManager configs, PlatformScheduler scheduler, MessageService messages,
                        RegionalBanStore store, RegionalProfileStore profiles, RegionalPreferences ownership,
                        PlayerWriteQueue writes, Logger logger, RegionalIpBanAccess ipBans) {
        this.configs = configs;
        this.scheduler = scheduler;
        this.messages = messages;
        this.store = store;
        this.profiles = profiles;
        this.ownership = ownership;
        this.writes = writes;
        this.logger = logger;
        this.ipBans = ipBans;
    }

    static boolean enabled(ConfigurationManager configs) {
        return configs.file(CONFIG).getBoolean("enabled", true);
    }

    void install(Plugin plugin) {
        org.bukkit.Bukkit.getPluginManager().registerEvents(this, plugin);
        RegionalMuteSessions.registerPaperEvent(plugin, this, "io.papermc.paper.event.player.AsyncChatEvent",
                EventPriority.HIGH, event -> {
                    if (event instanceof Cancellable chat) gate(event.getPlayer(), chat);
                });
    }

    /** Already-owned player reference and lease, sampled on the player's scheduler. */
    boolean admit(Player player, FencedPlayerWrite lease, Runnable ready) {
        if (!enabled(configs) && ipBans == null) return true;
        if (closed) return false;
        UUID id = player.getUniqueId();
        var current = admissions.compute(id, (key, existing) -> existing != null && existing.same(player, lease)
                ? existing : new Admission(player, lease, ready, address(player)));
        if (closed) { admissions.remove(id, current); return false; }
        Policy policy = current.policy.get();
        if (!policy.clear() && !current.recheck.get()) review(id, current, 3);
        return policy.clear();
    }

    private void review(UUID id, Admission admission, int attempts) {
        if (!admission.reviewing.compareAndSet(false, true)) return;
        Policy expected = admission.policy.get();
        writes.submit(id, () -> {
            if (!owns(id, admission) || admission.policy.get() != expected) return null;
            var account = enabled(configs) ? store.read(id).active() : null;
            var policy = new Policy(true, account, account == null ? activeIpBan(admission) : null);
            return owns(id, admission) && admission.policy.compareAndSet(expected, policy) ? policy : null;
        }).whenComplete((policy, failure) -> {
            Runnable retired = () -> admission.reviewing.set(false);
            Runnable complete = () -> {
                    retired.run();
                    if (!owns(id, admission)) return;
                    if (failure != null) {
                        if (admission.policy.get() != expected) return;
                        if (attempts > 1) scheduler.runLaterEntity(admission.player,
                                () -> review(id, admission, attempts - 1), () -> { }, 10);
                        else admission.player.kickPlayer(messages.legacy(
                                "<orange>Could not verify account access. Please reconnect shortly.</orange>", Map.of()));
                        return;
                    }
                    if (policy == null || admission.policy.get() != policy) return;
                    if (policy.clear()) admission.ready.run();
                    else kick(id, admission, policy);
            };
            try { scheduler.runEntity(admission.player, complete, retired); }
            catch (RuntimeException | LinkageError unavailable) { retired.run(); }
        });
    }

    boolean allowedToCapture(UUID player) {
        if (enabled(configs) && store.read(player).active() != null) return false;
        if (ipBans == null) return true;
        var admission = admissions.get(player);
        return admission != null && admission.address != null && activeIpBan(admission) == null;
    }

    CompletableFuture<Optional<RegionalPunishmentCommands.OfflineTarget>> find(String account) {
        return writes.submit(CONSOLE, () -> {
            UUID id = account.length() == 36 ? UUID.fromString(account) : null;
            var known = profiles.find(id, id == null ? account : null, null);
            if (known.isPresent()) {
                var profile = known.orElseThrow();
                return Optional.of(new RegionalPunishmentCommands.OfflineTarget(profile.player(), profile.name()));
            }
            var active = id == null ? null : store.read(id).active();
            return active == null ? Optional.empty()
                    : Optional.of(new RegionalPunishmentCommands.OfflineTarget(id, active.playerName()));
        });
    }

    @Override
    public CompletableFuture<Integer> mutate(Player player, RegionalPunishmentCommands.Change change, BooleanSupplier current) {
        var actor = new RegionalBanStore.Actor(change.actor().id(), change.actor().name(), change.actor().authority());
        if (change.action() == RegionalPunishmentCommands.Action.UNBAN_IP) {
            if (ipBans == null) return CompletableFuture.failedFuture(new ModerationDeniedException("Shared Regional IP bans are disabled."));
            return writes.submit(CONSOLE, () -> ipBans.store().revoke(change.operation(), actor, change.target().id(),
                    change.reason(), current) ? 1 : 0);
        }
        var target = new RegionalBanStore.Target(change.target().id(), change.target().name(), change.target().authority());
        var admission = admissions.get(target.id());
        boolean local = admission != null && admission.same(player, target.authority());
        if (change.action() == RegionalPunishmentCommands.Action.IP_BAN)
            return ipBan(actor, target, local ? admission : null, change, current);
        boolean hold = local && (!change.revoking() || ipBans != null);
        if (hold) admission.policy.set(new Policy(false, null, null));
        return writes.submit(target.id(), () -> {
            if (!current.getAsBoolean()) throw new ModerationDeniedException("The player or staff session changed. Run the command again.");
            var result = change.revoking() ? store.revoke(change.operation(), actor, target, change.reason(), current)
                    : new RegionalBanStore.Revocation(1, change.preset() == null
                        ? store.apply(change.operation(), actor, target,
                                change.type(), change.durationMillis(), change.reason(), change.evidence(), current)
                        : store.apply(change.operation(), actor, target,
                                change.type(), change.durationMillis(), change.reason(), change.evidence(), change.preset(), current));
            if (local && admissions.get(target.id()) == admission) {
                var account = result.snapshot().active();
                var policy = new Policy(true, account, account == null ? activeIpBan(admission) : null);
                admission.policy.set(policy);
                if (!policy.clear()) {
                    try {
                        scheduler.runEntity(player, () -> kick(target.id(), admission, policy), () -> { });
                    } catch (RuntimeException | LinkageError unavailable) {
                        logger.warning("Regional account ban " + change.operation() + " saved. Disconnect could not be scheduled.");
                    }
                }
            }
            return result.count();
        }).whenComplete((result, failure) -> {
            if (failure != null && hold && owns(target.id(), admission)) {
                // A lost commit reply is not evidence that the previous allow state still applies.
                review(target.id(), admission, 3);
            }
        });
    }

    private CompletableFuture<Integer> ipBan(RegionalBanStore.Actor actor, RegionalBanStore.Target target,
                                             Admission admission, RegionalPunishmentCommands.Change change,
                                             BooleanSupplier current) {
        if (ipBans == null || admission == null || admission.address == null)
            return CompletableFuture.failedFuture(new ModerationDeniedException("The target's forwarded address is unavailable."));
        if (actor.authority() != null) {
            var staff = admissions.get(actor.id());
            if (staff == null || !staff.lease.equals(actor.authority()) || staff.address == null)
                return CompletableFuture.failedFuture(new ModerationDeniedException("Your forwarded address could not be verified."));
            if (admission.address.equals(staff.address))
                return CompletableFuture.failedFuture(new ModerationDeniedException("This IP ban would also block your connection."));
        }
        admission.policy.set(new Policy(false, null, null));
        return writes.submit(target.id(), () -> {
            ipBans.store().apply(change.operation(), actor, target, admission.address, change.durationMillis(),
                    change.reason(), change.evidence(), current);
            return 1;
        }).whenComplete((result, failure) -> {
            if (owns(target.id(), admission)) review(target.id(), admission, 3);
        });
    }

    private String address(Player player) {
        if (ipBans == null) return null;
        try { return ipBans.address(player); }
        catch (RuntimeException | LinkageError unavailable) { return null; }
    }

    private UUID activeIpBan(Admission admission) {
        if (ipBans == null) return null;
        if (admission.address == null) throw new RegionalIpBanAccess.Unavailable();
        return ipBans.store().active(admission.address);
    }

    private void kick(UUID id, Admission admission, Policy policy) {
        if (!owns(id, admission) || !policy.checked() || policy.clear() || admission.policy.get() != policy) return;
        UUID reference = policy.account() == null ? policy.ipBan() : policy.account().id();
        try {
            String denial = policy.account() == null ? RegionalIpBanAccess.denialMessage(configs, messages, reference)
                    : denialMessage(configs, messages, policy.account());
            admission.player.kickPlayer(denial);
        } catch (RuntimeException | LinkageError failure) {
            logger.warning("Regional restriction " + reference + " remains active. Disconnect delivery could not be confirmed.");
        }
        // If another plugin cancels the kick, keep access paused and pick up a later revoke or expiry.
        if (admission.player.isOnline() && admission.recheck.compareAndSet(false, true)) {
            scheduler.runLaterEntity(admission.player, () -> {
                admission.recheck.set(false);
                if (!admission.policy.get().clear() && owns(id, admission)) review(id, admission, 3);
            }, () -> admission.recheck.set(false), 40);
        }
    }

    static String denialMessage(ConfigurationManager configs, MessageService messages, PunishmentRecord record) {
        String url = configs.file(PunishmentPolicy.FILE).getString("appeal-url", "");
        String appeal = record.id() + (url.isBlank() ? "" : " · " + url.replace("{id}", record.id().toString()));
        String heading = record.type() == PunishmentType.BLACKLIST
                ? "<red>You are blacklisted from this network.</red>"
                : "<red>You are banned from this server.</red>";
        return messages.legacy(heading + "<newline>"
                        + "<gray>Reason <body><reason></body></gray><newline>"
                        + "<gray>Duration <body><duration></body></gray><newline>"
                        + "<gray>Appeal reference <appeal></gray>",
                Map.of("reason", record.reason(), "duration", DurationParser.describe(record.durationMillis()), "appeal", appeal));
    }

    void retire(UUID player) { admissions.remove(player); }

    void retire(Player player) {
        admissions.computeIfPresent(player.getUniqueId(), (ignored, admission) ->
                admission.player == player ? null : admission);
    }

    private boolean owns(UUID id, Admission admission) {
        try {
            return !closed && admissions.get(id) == admission
                    && ownership.authority(id).filter(admission.lease::equals).isPresent();
        } catch (RuntimeException | LinkageError unavailable) { return false; }
    }

    boolean allowsCommands(Player player) {
        if (closed) return false;
        if (!enabled(configs) && ipBans == null) return true;
        var admission = admissions.get(player.getUniqueId());
        return admission != null && admission.player == player && admission.policy.get().clear();
    }

    private void gate(Player player, Cancellable event) {
        if (!closed && !allowsCommands(player)) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onCommand(PlayerCommandPreprocessEvent event) { gate(event.getPlayer(), event); }
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onChat(AsyncPlayerChatEvent event) { gate(event.getPlayer(), event); }
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent event) {
        if (!(event instanceof PlayerTeleportEvent)) gate(event.getPlayer(), event);
    }
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onInteract(PlayerInteractEvent event) { gate(event.getPlayer(), event); }
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onInteractEntity(PlayerInteractEntityEvent event) { gate(event.getPlayer(), event); }
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) { gate(event.getPlayer(), event); }
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent event) { gate(event.getPlayer(), event); }
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onClick(InventoryClickEvent event) {
        if (event.getWhoClicked() instanceof Player player) gate(player, event);
    }
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDrag(InventoryDragEvent event) {
        if (event.getWhoClicked() instanceof Player player) gate(player, event);
    }
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDamage(EntityDamageByEntityEvent event) {
        if (event.getDamager() instanceof Player player) gate(player, event);
    }
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDrop(PlayerDropItemEvent event) { gate(event.getPlayer(), event); }
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPickup(EntityPickupItemEvent event) {
        if (event.getEntity() instanceof Player player) gate(player, event);
    }

    @Override public void close() { closed = true; admissions.clear(); }

    private record Policy(boolean checked, PunishmentRecord account, UUID ipBan) {
        static final Policy PENDING = new Policy(false, null, null);
        boolean clear() { return checked && account == null && ipBan == null; }
    }

    private static final class Admission {
        final Player player;
        final FencedPlayerWrite lease;
        final Runnable ready;
        final String address;
        final AtomicBoolean reviewing = new AtomicBoolean();
        final AtomicBoolean recheck = new AtomicBoolean();
        final AtomicReference<Policy> policy = new AtomicReference<>(Policy.PENDING);

        Admission(Player player, FencedPlayerWrite lease, Runnable ready, String address) {
            this.player = player;
            this.lease = lease;
            this.ready = ready;
            this.address = address;
        }

        boolean same(Player player, FencedPlayerWrite lease) { return this.player == player && this.lease.equals(lease); }
    }
}

