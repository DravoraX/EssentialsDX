package com.dravorax.essentialsdx.signs;

import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.util.Collections;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import org.bukkit.Location;
import org.bukkit.ChatColor;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.block.Sign;
import org.bukkit.block.sign.Side;
import org.bukkit.command.PluginCommand;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.SignChangeEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

/** Persistent, permission-checked sign buttons; all block reads stay on their owning region. */
@SuppressWarnings("deprecation") // Spigot's sign lines use legacy strings; MessageService handles formatting.
public final class SignsListener implements Listener, AutoCloseable {
    public static final String FILE = "modules/signs/config.yml";
    private final JavaPlugin plugin;
    private final ConfigurationManager configurations;
    private final MessageService messages;
    private final PlatformScheduler scheduler;
    private final NamespacedKey markerKey;
    private final NamespacedKey creatorKey;
    private final Map<SignChangeEvent, Change> prepared = Collections.synchronizedMap(new WeakHashMap<>());
    private final Map<BlockKey, UUID> pending = new ConcurrentHashMap<>();
    private final Map<UUID, Long> nextUse = new ConcurrentHashMap<>();
    private final AtomicBoolean closed = new AtomicBoolean();

    public SignsListener(final JavaPlugin plugin, final ConfigurationManager configurations,
                         final MessageService messages, final PlatformScheduler scheduler) {
        this.plugin = plugin;
        this.configurations = configurations;
        this.messages = messages;
        this.scheduler = scheduler;
        markerKey = new NamespacedKey(plugin, "interactive_sign");
        creatorKey = new NamespacedKey(plugin, "interactive_sign_creator");
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onSignChange(final SignChangeEvent event) {
        if (!enabled() || !(event.getBlock().getState() instanceof Sign sign)) return;
        final Optional<SignAction> existing = action(sign);
        // A sign is one button, not two independent actions. Only its front creates a marker.
        if (existing.isPresent() && !permitted(event.getPlayer(), existing.get(), "break")) {
            deny(event);
            return;
        }
        final String first = event.getLine(0);
        final boolean requested = first != null && first.trim().equalsIgnoreCase(
                configurations.file(FILE).getString("creation-header", "[edx]"));
        if (!requested && existing.isEmpty()) return;
        if (event.getSide() != Side.FRONT) {
            if (requested || existing.isPresent()) {
                event.setCancelled(true);
                send(event.getPlayer(), "front-only", "<orange>Create the button on the front of the sign.</orange>");
            }
            return;
        }
        SignAction replacement = null;
        if (requested) {
            final Optional<SignAction> parsed = SignAction.fromInput(event.getLine(1), event.getLine(2));
            if (parsed.isEmpty() || !typeEnabled(parsed.get())) {
                event.setCancelled(true);
                send(event.getPlayer(), "invalid", "<red>Invalid sign. Use kit, warp, spawn, workbench, or balance.</red>");
                return;
            }
            replacement = parsed.get();
            if (!permitted(event.getPlayer(), replacement, "create")) {
                deny(event);
                return;
            }
            final Map<String, String> values = Map.of("type", replacement.type().id(), "target", replacement.target());
            final var lines = configurations.file(FILE).getStringList("types." + replacement.type().id() + ".lines");
            final String[] fallback = {"<orange><bold>EssentialsDX</bold></orange>",
                    "<lime><type></lime>", "<white><target></white>", "<muted>Right click</muted>"};
            for (int i = 0; i < 4; i++) event.setLine(i, messages.legacy(i < lines.size() ? lines.get(i) : fallback[i], values));
        }
        final Location location = event.getBlock().getLocation();
        final BlockKey block = BlockKey.of(location);
        final UUID token = UUID.randomUUID();
        pending.put(block, token);
        prepared.put(event, new Change(location, block, token, replacement, event.getLines().clone(),
                event.getPlayer().getUniqueId(), event.getPlayer().getName()));
    }

    /** Observe the final normal-priority result; do not activate a sign rejected by a protection plugin. */
    @EventHandler(priority = EventPriority.MONITOR)
    public void finishSignChange(final SignChangeEvent event) {
        final Change change = prepared.remove(event);
        if (change == null) return;
        if (event.isCancelled()) {
            pending.remove(change.block(), change.token());
            return;
        }
        scheduler.runRegion(change.location(), () -> {
            try {
                // Recheck after dispatch too: even a (non-standard) late MONITOR cancellation is respected.
                if (!enabled() || event.isCancelled() || !change.token().equals(pending.get(change.block()))
                        || !change.location().getWorld().isChunkLoaded(change.block().x() >> 4, change.block().z() >> 4)) return;
                final Block block = change.location().getBlock();
                if (!(block.getState() instanceof Sign sign)) return;
                for (int i = 0; i < 4; i++) {
                    // The native legacy/component round trip can reorder/reset formatting codes.
                    // Match visible text, so that normalization does not disable valid buttons.
                    if (!Objects.equals(ChatColor.stripColor(change.lines()[i]),
                            ChatColor.stripColor(sign.getSide(Side.FRONT).getLine(i)))) return;
                }
                if (change.action() == null) {
                    sign.getPersistentDataContainer().remove(markerKey);
                    sign.getPersistentDataContainer().remove(creatorKey);
                } else {
                    if (!typeEnabled(change.action())) return;
                    sign.getPersistentDataContainer().set(markerKey, PersistentDataType.STRING, change.action().marker());
                    sign.getPersistentDataContainer().set(creatorKey, PersistentDataType.STRING, change.creator().toString());
                    // Vanilla owns the sign rendering, but cannot open the text editor on this button.
                    sign.setWaxed(true);
                }
                if (sign.update(false, false) && configurations.file(FILE).getBoolean("audit-creation", true)) {
                    plugin.getLogger().info("[Signs] " + change.creatorName() + " "
                            + (change.action() == null ? "removed" : "created " + change.action().marker())
                            + " at " + change.block());
                }
            } finally { pending.remove(change.block(), change.token()); }
        }, () -> pending.remove(change.block(), change.token()));
    }

    /** MONITOR is intentionally read-only: claim/protection plugins retain the final say on interaction. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onInteract(final PlayerInteractEvent event) {
        if (!enabled() || event.getAction() != Action.RIGHT_CLICK_BLOCK || event.getHand() != EquipmentSlot.HAND
                || event.useInteractedBlock() == Event.Result.DENY || event.getClickedBlock() == null
                || !signBlock(event.getClickedBlock())
                || !(event.getClickedBlock().getState() instanceof Sign sign)) return;
        final Optional<SignAction> parsed = action(sign);
        if (parsed.isEmpty() || !typeEnabled(parsed.get())) return;
        final SignAction action = parsed.get();
        final Player player = event.getPlayer();
        final UUID playerId = player.getUniqueId();
        if (!mayUse(player, action)) {
            messages.send(player, "error.no-permission");
            return;
        }
        final long now = System.nanoTime();
        final long interval = Math.max(100L, Math.min(60_000L,
                configurations.file(FILE).getLong("use-cooldown-milliseconds", 750L))) * 1_000_000L;
        if (!reserveUse(playerId, now, interval)) return;
        scheduler.runEntity(player, () -> {
            // Permission and module reloads between click and callback must not grant stale authorization.
            if (!enabled() || event.useInteractedBlock() == Event.Result.DENY || !typeEnabled(action)) return;
            if (!mayUse(player, action)) {
                messages.send(player, "error.no-permission");
                return;
            }
            final PluginCommand command = plugin.getCommand(action.type().command());
            if (command == null) {
                send(player, "unavailable", "<red>This sign action is unavailable.</red>");
                return;
            }
            // Resolve only this plugin's registered command, never the server command map or console.
            command.execute(player, action.type().command(), action.arguments());
            messages.playSound(player, configurations.file(FILE).getString("use-sound", "ui.button.click"), 0.3f, 1.2f);
        }, () -> nextUse.remove(playerId));
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBreak(final BlockBreakEvent event) {
        if (!enabled() || !signBlock(event.getBlock()) || !(event.getBlock().getState() instanceof Sign sign)) return;
        action(sign).ifPresent(action -> {
            if (!permitted(event.getPlayer(), action, "break")) {
                event.setCancelled(true);
                messages.send(event.getPlayer(), "error.no-permission");
            }
        });
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void finishBreak(final BlockBreakEvent event) {
        if (!pending.isEmpty() && signBlock(event.getBlock())) pending.remove(BlockKey.of(event.getBlock().getLocation()));
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onEntityExplosion(final EntityExplodeEvent event) {
        if (protectExplosions()) event.blockList().removeIf(this::marked);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBlockExplosion(final BlockExplodeEvent event) {
        if (protectExplosions()) event.blockList().removeIf(this::marked);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(final PlayerQuitEvent event) { nextUse.remove(event.getPlayer().getUniqueId()); }

    boolean reserveUse(final UUID player, final long now, final long interval) {
        final AtomicBoolean accepted = new AtomicBoolean();
        nextUse.compute(player, (ignored, deadline) -> {
            if (deadline != null && now - deadline < 0) return deadline;
            accepted.set(true);
            return now + interval;
        });
        return accepted.get();
    }

    private boolean enabled() { return !closed.get() && configurations.file(FILE).getBoolean("enabled", false); }
    private boolean typeEnabled(final SignAction action) {
        return configurations.file(FILE).getBoolean("types." + action.type().id() + ".enabled", true);
    }
    private boolean protectExplosions() {
        return enabled() && configurations.file(FILE).getBoolean("protect-from-explosions", true);
    }
    private static boolean signBlock(final Block block) { return block.getType().name().endsWith("_SIGN"); }
    private boolean marked(final Block block) {
        // Avoid allocating block-state snapshots for every ordinary block in a large explosion.
        return signBlock(block) && block.getState() instanceof Sign sign && action(sign).isPresent();
    }
    private Optional<SignAction> action(final Sign sign) {
        return SignAction.fromMarker(sign.getPersistentDataContainer().get(markerKey, PersistentDataType.STRING));
    }
    private boolean permitted(final Player player, final SignAction action, final String operation) {
        return player.hasPermission("essentialsdx.signs." + operation) && player.hasPermission(action.permission(operation));
    }
    private boolean mayUse(final Player player, final SignAction action) {
        return permitted(player, action, "use") && player.hasPermission(action.type().commandPermission());
    }
    private void deny(final SignChangeEvent event) {
        event.setCancelled(true);
        messages.send(event.getPlayer(), "error.no-permission");
    }
    private void send(final Player player, final String key, final String fallback) {
        messages.sendRaw(player, configurations.file(FILE).getString("messages." + key, fallback));
    }

    @Override public void close() {
        closed.set(true);
        prepared.clear();
        pending.clear();
        nextUse.clear();
    }

    private record BlockKey(UUID world, int x, int y, int z) {
        static BlockKey of(final Location location) {
            return new BlockKey(location.getWorld().getUID(), location.getBlockX(), location.getBlockY(), location.getBlockZ());
        }
    }
    private record Change(Location location, BlockKey block, UUID token, SignAction action,
                          String[] lines, UUID creator, String creatorName) { }
}
