package com.dravorax.essentialsdx.menu;

import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.economy.EconomyService;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.menu.dialog.DialogRenderer;
import com.dravorax.essentialsdx.menu.dialog.DialogSprite;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.SkullMeta;

/** Bounded, read-only snapshots. Pagination never queries storage or resolves remote skins. */
public final class BalanceTopMenuController implements Listener, AutoCloseable {
    public static final String FILE = "modules/economy/baltop-menu.yml";
    private static final String CONFIG = "modules/economy/config.yml";
    private static final Map<String, Integer> CONTROLS = Map.of("overview", 4, "previous", 45, "close", 49, "next", 53);
    private final ConfigurationManager configurations;
    private final MessageService messages;
    private final PlatformScheduler scheduler;
    private final EconomyService economy;
    private final Semaphore pendingDisplays = new Semaphore(128);
    private final AtomicBoolean closed = new AtomicBoolean();
    private Refresh refresh;

    public BalanceTopMenuController(ConfigurationManager configurations, MessageService messages,
                                    PlatformScheduler scheduler, EconomyService economy) {
        this.configurations = configurations;
        this.messages = messages;
        this.scheduler = scheduler;
        this.economy = economy;
    }

    private boolean allowed(Player player) {
        return !closed.get() && player.isOnline() && player.hasPermission("essentialsdx.command.baltop")
                && configurations.file(CONFIG).getBoolean("enabled", true)
                && configurations.file(CONFIG).getBoolean("commands.baltop", true)
                && configurations.file(FILE).getBoolean("enabled", true);
    }

    public void open(Player player) {
        if (!allowed(player)) return;
        var current = MenuPresentation.currentInventory(messages, player);
        if (current != null && current.getHolder() instanceof Session prior && prior.loading) return;
        if (!pendingDisplays.tryAcquire()) {
            messages.sendRaw(player, configurations.file(FILE).getString("busy-message", "<aqua>Leaderboard busy. Try again shortly.</aqua>"), Map.of());
            return;
        }
        final long revision = configurations.revision();
        final int limit = Math.max(1, Math.min(100, configurations.file(CONFIG).getInt("baltop-size", 10)));
        final long lifetime = TimeUnit.SECONDS.toNanos(Math.clamp(configurations.file(FILE).getInt("cache-seconds", 5), 0, 60));
        final Session loading = new Session(player.getUniqueId(), revision, List.of(), 0, true);
        // No player state is touched by the worker; a closed/replaced view is never reopened.
        try {
            loading.inventory = MenuPresentation.create(messages, loading, 27, messages.menuLegacy(
                    configurations.file(FILE).getString("loading-title", "<aqua>Lᴏᴀᴅɪɴɢ Bᴀʟᴀɴᴄᴇs</aqua>"), Map.of()), "baltop-loading");
            loading.inventory.setItem(13, item("loading", Material.CLOCK, Map.of()));
            MenuPresentation.openReadOnly(messages, player, loading.inventory, List.of(13));
        } catch (RuntimeException failure) {
            pendingDisplays.release();
            throw failure;
        }
        final Refresh request = sharedRead(revision);
        if (request == null) {
            pendingDisplays.release();
            if (MenuPresentation.currentInventory(messages, player) == loading.inventory) MenuPresentation.close(messages, player);
            messages.sendRaw(player, configurations.file(FILE).getString("busy-message", "<aqua>Leaderboard busy. Try again shortly.</aqua>"), Map.of());
            return;
        }
        request.result.whenComplete((entries, failure) -> {
            pendingDisplays.release();
            scheduler.runEntity(player, () -> {
                if (!valid(player, loading)) return;
                if (failure == null) show(player, entries, 0, revision);
                else {
                    MenuPresentation.close(messages, player);
                    messages.send(player, "economy.failed", Map.of("reason", "Leaderboard could not be loaded. Try again."));
                }
            }, () -> { });
        });
        if (!request.started.compareAndSet(false, true) || request.result.isDone()) return;
        Runnable fetch = () -> {
            try {
                if (closed.get()) throw new IllegalStateException("Leaderboard closed");
                var entries = snapshot(economy.top(limit), limit);
                request.expires = System.nanoTime() + lifetime;
                request.result.complete(entries);
            } catch (RuntimeException failure) {
                request.result.completeExceptionally(failure);
            }
        };
        if (economy.requiresAsyncLeaderboard()) {
            try {
                scheduler.runAsync(fetch, () -> request.result.completeExceptionally(
                        new IllegalStateException("Leaderboard scheduler unavailable")));
            } catch (RejectedExecutionException ignored) {
                // The scheduler already notified the shared request.
            }
        } else fetch.run(); // Vault provider contracts may require the command's original thread.
    }

    private synchronized Refresh sharedRead(long revision) {
        if (closed.get()) return null;
        if (refresh != null) {
            if (!refresh.result.isDone()) return refresh.revision == revision ? refresh : null;
            if (refresh.revision == revision && !refresh.result.isCompletedExceptionally()
                    && System.nanoTime() - refresh.expires < 0) return refresh;
        }
        refresh = new Refresh(revision);
        return refresh;
    }

    static List<EconomyService.BalanceEntry> snapshot(List<EconomyService.BalanceEntry> entries, int limit) {
        return entries.stream().filter(entry -> entry != null && entry.playerId() != null && entry.balance() != null)
                .sorted(EconomyService.BalanceEntry.RANKING)
                .limit(Math.max(1, Math.min(100, limit))).toList();
    }

    private boolean valid(Player player, Session session) {
        return session.owner.equals(player.getUniqueId()) && allowed(player)
                && session.revision == configurations.revision()
                && MenuPresentation.currentInventory(messages, player) == session.inventory;
    }

    private void show(Player viewer, List<EconomyService.BalanceEntry> entries, int requestedPage, long revision) {
        if (!allowed(viewer) || configurations.revision() != revision) return;
        final var file = configurations.file(FILE);
        final int size = Math.max(27, Math.min(54, file.getInt("size", 54))) / 9 * 9;
        final var controls = MenuSlots.controls(file, size, CONTROLS);
        final List<Integer> slots = MenuSlots.content(file.getIntegerList("content-slots"), size, Set.copyOf(controls.values()));
        boolean dialog = MenuPresentation.usesDialog(messages, "baltop");
        int capacity = dialog ? Math.min(slots.size(), Math.clamp(file.getInt("dialog-page-size", 6), 1, 12)) : slots.size();
        final int pages = Math.max(1, (entries.size() + capacity - 1) / capacity);
        final int page = Math.max(0, Math.min(pages - 1, requestedPage));
        final Map<String, Object> values = Map.of("page", page + 1, "pages", pages, "entries", entries.size(), "provider", economy.providerName());
        final Session session = new Session(viewer.getUniqueId(), revision, entries, page, false);
        session.inventory = MenuPresentation.create(messages, session, size, messages.menuLegacy(file.getString("title", "Bᴀʟᴀɴᴄᴇ Lᴇᴀᴅᴇʀʙᴏᴀʀᴅ"), values), "baltop");
        session.controls = controls;
        if (file.getBoolean("filler-enabled", false)) {
            final ItemStack filler = item("filler", Material.BLACK_STAINED_GLASS_PANE, values);
            for (int slot = 0; slot < size; slot++) session.inventory.setItem(slot, filler);
        }
        session.inventory.setItem(controls.get("overview"), item("overview", Material.GOLD_INGOT, values));
        session.inventory.setItem(controls.get("close"), item("close", Material.BARRIER, values));
        if (page > 0) session.inventory.setItem(controls.get("previous"), item("previous", Material.ORANGE_DYE, values));
        if (page + 1 < pages) session.inventory.setItem(controls.get("next"), item("next", Material.LIME_DYE, values));
        session.pages = pages;
        if (entries.isEmpty()) session.inventory.setItem(slots.get(slots.size() / 2), item("empty", Material.PAPER, values));
        for (int index = page * capacity; index < Math.min(entries.size(), (page + 1) * capacity); index++) {
            final var entry = entries.get(index);
            final int slot = slots.get(index % capacity);
            final var entryValues = entryValues(entry, index);
            session.inventory.setItem(slot, item("entry", Material.PLAYER_HEAD, entryValues));
        }
        if (dialog && openDialog(viewer, session, capacity)) {
            playOpen(viewer, file);
            return;
        }
        MenuPresentation.open(messages, viewer, session.inventory,
                List.of(session.controls.get("close"), session.controls.get("previous"), session.controls.get("next")),
                (slot, click) -> select(viewer, session, slot, click));
        playOpen(viewer, file);
        // Use available ONLINE profiles only, on their owning region. No HTTP or offline disk scans.
        if (file.getBoolean("player-heads", true) && file.getString("entry-texture", "").isBlank()) {
            for (int index = page * capacity; index < Math.min(entries.size(), (page + 1) * capacity); index++) {
                final Player online = Bukkit.getPlayer(entries.get(index).playerId());
                final int slot = slots.get(index % capacity);
                if (online == null || !viewer.canSee(online)) continue;
                scheduler.runEntity(online, () -> {
                    final var profile = online.getPlayerProfile().clone();
                    if (profile.getTextures().getSkin() == null) return; // Never submit an incomplete profile for resolution.
                    scheduler.runEntity(viewer, () -> {
                        if (!valid(viewer, session)) return;
                        final var stack = session.inventory.getItem(slot);
                        if (stack != null && stack.getItemMeta() instanceof SkullMeta skull) {
                            skull.setOwnerProfile(profile); stack.setItemMeta(skull);
                            session.inventory.setItem(slot, stack);
                        }
                    }, () -> { });
                }, () -> { });
            }
        }
    }

    private Map<String, Object> entryValues(EconomyService.BalanceEntry entry, int index) {
        return Map.of("position", index + 1, "player", entry.playerName() == null ? entry.playerId().toString() : entry.playerName(),
                "balance", economy.format(entry.balance()));
    }

    private boolean openDialog(Player viewer, Session session, int capacity) {
        var menu = configurations.file(FILE);
        var lines = new ArrayList<DialogRenderer.Line>();
        var row = menu.getString("dialog-row", "<muted>#<position></muted>  <body><player></body>  ·  <body><balance></body>");
        int start = session.page * capacity;
        for (int index = start; index < Math.min(session.entries.size(), start + capacity); index++) {
            var sprite = index == 0 ? DialogSprite.of(Material.GOLD_INGOT) : null;
            lines.add(new DialogRenderer.Line(MenuPresentation.dialogText(messages, row,
                    entryValues(session.entries.get(index), index)), sprite));
        }
        if (lines.isEmpty()) lines.add(new DialogRenderer.Line(MenuPresentation.dialogText(messages,
                menu.getString("dialog-empty", "<muted>No ranked balances yet.</muted>"), Map.of()), null));
        var buttons = new ArrayList<DialogRenderer.Button>();
        if (session.page > 0) buttons.add(dialogButton("previous", "Pʀᴇᴠɪᴏᴜs"));
        if (session.page + 1 < session.pages) buttons.add(dialogButton("next", "Nᴇxᴛ"));
        var view = new DialogRenderer.View(net.kyori.adventure.text.Component.empty(), lines, List.of(), buttons,
                null, buttons.size() == 2 ? 2 : 1, true, dialogButton("close", "Cʟᴏsᴇ"));
        return MenuPresentation.openGrid(messages, viewer, session.inventory, view, (action, value) -> {
            if (valid(viewer, session) && session.controls.containsKey(action)) {
                select(viewer, session, session.controls.get(action), org.bukkit.event.inventory.ClickType.LEFT);
            }
        });
    }

    private DialogRenderer.Button dialogButton(String control, String fallback) {
        return new DialogRenderer.Button(control, MenuPresentation.dialogText(messages,
                configurations.file(FILE).getString(control + "-name", fallback), Map.of()), null);
    }

    private void playOpen(Player viewer, org.bukkit.configuration.ConfigurationSection file) {
        messages.playSound(viewer, file.getString("open-sound", "minecraft:block.note_block.chime"),
                (float) file.getDouble("sound-volume", 0.4), (float) file.getDouble("sound-pitch", 1.15));
    }

    private ItemStack item(String key, Material fallback, Map<String, ?> values) {
        return MenuItems.configured(configurations.file(FILE), key, fallback, key, List.of(), messages, values);
    }

    @EventHandler public void onClick(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof Session session)) return;
        event.setCancelled(true); // Bottom-inventory shift/number/double clicks are also read-only.
        if (event.getWhoClicked() instanceof Player player) select(player, session, event.getRawSlot(), event.getClick());
    }

    private void select(Player player, Session session, int slot, org.bukkit.event.inventory.ClickType click) {
        if (click != org.bukkit.event.inventory.ClickType.LEFT && click != org.bukkit.event.inventory.ClickType.RIGHT) return;
        if (session.loading || !valid(player, session)) return;
        if (slot < 0 || slot >= session.inventory.getSize()) return;
        if (slot == session.controls.get("close")) {
            MenuTransitions.nextTick(messages, scheduler, player, session.inventory, () -> MenuPresentation.close(messages, player));
        } else if (slot == session.controls.get("previous") && session.page > 0) {
            MenuTransitions.nextTick(messages, scheduler, player, session.inventory, () -> show(player, session.entries, session.page - 1, session.revision));
        } else if (slot == session.controls.get("next") && session.page + 1 < session.pages) {
            MenuTransitions.nextTick(messages, scheduler, player, session.inventory, () -> show(player, session.entries, session.page + 1, session.revision));
        }
    }

    @EventHandler public void onDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof Session) event.setCancelled(true);
    }

    @Override public synchronized void close() {
        closed.set(true);
        if (refresh != null) {
            refresh.result.completeExceptionally(new IllegalStateException("Leaderboard closed"));
            refresh = null;
        }
    }

    private static final class Refresh {
        final long revision;
        final AtomicBoolean started = new AtomicBoolean();
        final CompletableFuture<List<EconomyService.BalanceEntry>> result = new CompletableFuture<>();
        volatile long expires;

        Refresh(long revision) { this.revision = revision; }
    }

    private static final class Session implements InventoryHolder {
        final UUID owner;
        final long revision;
        final List<EconomyService.BalanceEntry> entries;
        final int page;
        final boolean loading;
        int pages;
        Map<String, Integer> controls = Map.of();
        Inventory inventory;
        Session(UUID owner, long revision, List<EconomyService.BalanceEntry> entries, int page, boolean loading) {
            this.owner = owner; this.revision = revision; this.entries = entries; this.page = page; this.loading = loading;
        }
        @Override public Inventory getInventory() { return inventory; }
    }
}
