package com.dravorax.essentialsdx.menu;

import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.moderation.DurationParser;
import com.dravorax.essentialsdx.moderation.HistoryArchive;
import com.dravorax.essentialsdx.moderation.PunishmentRecord;
import com.dravorax.essentialsdx.moderation.PunishmentService;
import com.dravorax.essentialsdx.moderation.PunishmentType;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;

/** Read-only, paginated punishment audit trail with status-distinct records. */
public final class HistoryMenuController implements Listener {
    private static final String FILE = "modules/moderation/history-menu.yml";
    private static final Map<String, Integer> CONTROLS = Map.of("overview", 4, "close", 49,
            "previous", 45, "next", 53);
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm z")
            .withZone(ZoneId.systemDefault());
    private final ConfigurationManager configurations;
    private final MessageService messages;
    private final com.dravorax.essentialsdx.platform.PlatformScheduler scheduler;
    private final PunishmentService punishments;

    public HistoryMenuController(final ConfigurationManager configurations, final MessageService messages,
                                 final PunishmentService punishments,
                               final com.dravorax.essentialsdx.platform.PlatformScheduler scheduler) {
        this.configurations = configurations;
        this.messages = messages;
        this.scheduler = scheduler;
        this.punishments = punishments;
    }

    public HistoryMenuController(ConfigurationManager configurations, MessageService messages,
                                 com.dravorax.essentialsdx.platform.PlatformScheduler scheduler) {
        this(configurations, messages, null, scheduler);
    }

    public record Entry(PunishmentRecord record, String status, HistoryArchive archive) { }

    public record Page(List<Entry> entries, int page, int pages, long total, long active) {
        public Page {
            entries = List.copyOf(entries);
        }
    }

    public int pageSize() {
        return validSlots(normalizeSize(configurations.file(FILE).getInt("size", 54))).size();
    }

    public void open(final Player viewer, final OfflinePlayer target, final boolean warningsOnly) {
        open(viewer, target, warningsOnly, false);
    }

    public void open(final Player viewer, final OfflinePlayer target, final boolean warningsOnly, final boolean includeArchived) {
        openPage(viewer, target, warningsOnly, includeArchived, 0);
    }

    private void openPage(final Player viewer, final OfflinePlayer target, final boolean warningsOnly,
                          final boolean includeArchived, final int requestedPage) {
        if (!authorized(viewer, warningsOnly, includeArchived)) return;
        int size = pageSize();
        var records = (includeArchived ? punishments.history(target.getUniqueId())
                : punishments.visibleHistory(target.getUniqueId())).stream()
                .filter(record -> !warningsOnly || record.type() == PunishmentType.WARN).toList();
        int pages = Math.max(1, Math.ceilDiv(records.size(), size));
        int page = Math.clamp(requestedPage, 0, pages - 1);
        int from = page * size;
        long now = System.currentTimeMillis();
        var entries = records.subList(from, Math.min(records.size(), from + size)).stream()
                .map(record -> new Entry(record, status(record, now), punishments.archiveInfo(record.id()).orElse(null)))
                .toList();
        long active = records.stream().filter(record -> record.effectiveAt(now)).count();
        showPage(viewer, name(target), target, warningsOnly, includeArchived,
                new Page(entries, page, pages, records.size(), active),
                targetPage -> openPage(viewer, target, warningsOnly, includeArchived, targetPage));
    }

    /** Renders a page already fetched on the storage worker. Navigation can load another page asynchronously. */
    public void showPage(Player viewer, String targetName, OfflinePlayer skin, boolean warningsOnly,
                         boolean includeArchived, Page history, IntConsumer navigate) {
        if (!authorized(viewer, warningsOnly, includeArchived)) return;
        int size = normalizeSize(configurations.file(FILE).getInt("size", 54));
        List<Integer> contentSlots = validSlots(size);
        int page = history.page();
        int pages = history.pages();
        final HistorySession session = new HistorySession();
        final Inventory inventory = MenuPresentation.create(messages, session, size, messages.menuLegacy(
                configurations.file(FILE).getString(includeArchived ? "audit-title" : warningsOnly ? "warnings-title" : "title",
                        "Hɪsᴛᴏʀʏ · <player>"), Map.of("player", targetName)), "history");
        session.inventory = inventory;
        fill(inventory);

        final var controls = MenuSlots.controls(configurations.file(FILE), size, CONTROLS);
        final int headSlot = controls.get("overview");
        final ItemStack overview = configuredItem("overview", Material.PLAYER_HEAD, Map.of(
                "player", targetName, "records", history.total(), "active", history.active(),
                "page", page + 1, "pages", pages));
        if (skin != null && overview.getItemMeta() instanceof SkullMeta skull) {
            skull.setOwningPlayer(skin);
            overview.setItemMeta(skull);
        }
        inventory.setItem(headSlot, overview);

        if (history.entries().isEmpty()) {
            inventory.setItem(bounded(configurations.file(FILE).getInt("empty-slot", 22), size),
                    configuredItem("empty", Material.LIGHT_GRAY_DYE, Map.of("player", targetName)));
        } else {
            for (int index = 0; index < Math.min(history.entries().size(), contentSlots.size()); index++) {
                Entry entry = history.entries().get(index);
                Material material = material(configurations.file(FILE)
                        .getString("status-materials." + entry.status().toLowerCase(Locale.ROOT), "PAPER"), Material.PAPER);
                inventory.setItem(contentSlots.get(index), recordItem(material, entry.record(), entry.status(), entry.archive()));
            }
        }

        final int close = controls.get("close");
        inventory.setItem(close, configuredItem("close", Material.BARRIER,
                Map.of("page", page + 1, "pages", pages)));
        session.action(close, clicker -> { });
        if (page > 0) {
            final int previous = controls.get("previous");
            inventory.setItem(previous, configuredItem("previous", Material.ORANGE_DYE,
                    Map.of("page", page, "pages", pages)));
            session.action(previous, clicker -> navigate.accept(page - 1));
        }
        if (page + 1 < pages) {
            final int next = controls.get("next");
            inventory.setItem(next, configuredItem("next", Material.LIME_DYE,
                    Map.of("page", page + 2, "pages", pages)));
            session.action(next, clicker -> navigate.accept(page + 1));
        }
        MenuPresentation.open(messages, viewer, inventory, session.actions.keySet(),
                (slot, click) -> select(viewer, session, slot));
        messages.sound(viewer, "menu-open", 0.45f, 1.2f);
    }

    private boolean authorized(Player viewer, boolean warningsOnly, boolean includeArchived) {
        String command = warningsOnly ? "warnings" : "history";
        var config = configurations.file("modules/moderation/config.yml");
        if (!config.getBoolean("enabled", true) || !config.getBoolean("commands." + command, true)) {
            messages.send(viewer, "error.module-disabled", Map.of("module", "moderation"));
            return false;
        }
        if (!viewer.hasPermission("essentialsdx.command." + command)
                || includeArchived && !viewer.hasPermission("essentialsdx.history.archived")) {
            messages.send(viewer, "error.no-permission");
            return false;
        }
        return true;
    }

    private ItemStack recordItem(Material material, PunishmentRecord record, String status, HistoryArchive archive) {
        final String ends = record.expiresAtEpochMilli() == 0L
                ? (record.effectiveAt(System.currentTimeMillis()) ? "Never" : "Not applicable")
                : DATE.format(Instant.ofEpochMilli(record.expiresAtEpochMilli()));
        final String evidence = record.evidence().isBlank() ? "None recorded" : record.evidence();
        final String hash = record.ipHash().isBlank() ? "Not recorded"
                : record.ipHash().substring(0, Math.min(12, record.ipHash().length())) + "…";
        final Map<String, Object> values = Map.ofEntries(
                Map.entry("id", record.id().toString().substring(0, 8)),
                Map.entry("type", readable(record.type().name())),
                Map.entry("status", readable(status)),
                Map.entry("staff", record.staffName()),
                Map.entry("date", DATE.format(Instant.ofEpochMilli(record.createdAtEpochMilli()))),
                Map.entry("reason", record.reason()),
                Map.entry("duration", DurationParser.describe(record.durationMillis())),
                Map.entry("ends", ends),
                Map.entry("evidence", evidence),
                Map.entry("reference", record.id().toString()),
                Map.entry("revoked_staff", record.revokedBy()),
                Map.entry("revoked_date", DATE.format(Instant.ofEpochMilli(record.revokedAtEpochMilli()))),
                Map.entry("revocation_reason", record.revocationReason()),
                Map.entry("ip_hash", hash));
        final ItemStack stack = new ItemStack(material);
        final ItemMeta meta = stack.getItemMeta();
        meta.setDisplayName(messages.menuLegacy(configurations.file(FILE)
                .getString("record-name", "<red><bold><type></bold></red> <muted>#<id></muted>"), values));
        meta.setLore(recordLore(record, values, archive));
        stack.setItemMeta(meta);
        return stack;
    }

    List<String> recordLore(final PunishmentRecord record, final Map<String, Object> values) {
        return recordLore(record, values, punishments.archiveInfo(record.id()).orElse(null));
    }

    private List<String> recordLore(PunishmentRecord record, Map<String, Object> values, HistoryArchive archive) {
        final List<String> lore = new ArrayList<>(configurations.file(FILE).getStringList("record-lore"));
        lore.add("<muted>Appeal reference: <reference></muted>");
        if (record.revokedAtEpochMilli() > 0) {
            lore.add("<aqua>Revoked by <revoked_staff> on <revoked_date></aqua>");
            lore.add("<muted>Audit reason: <revocation_reason></muted>");
        }
        if (configurations.file(FILE).getBoolean("show-ip-hash", false)) {
            lore.add("<muted>IP hash:</muted> <body><ip_hash></body>");
        }
        // Parse each authored template exactly once. Never feed serialized section-sign lore
        // back into MiniMessage (it rejects legacy codes and would also risk parsing user text).
        var rendered = new ArrayList<>(lore.stream().map(line -> messages.menuLegacy(line, values)).toList());
        if (archive != null) {
            Map<String, Object> audit = Map.of("staff", archive.actorName(), "reason", archive.reason(),
                    "date", DATE.format(Instant.ofEpochMilli(archive.archivedAt())), "reference", archive.operationId());
            var templates = configurations.file(FILE).getStringList("archive-lore");
            if (templates.isEmpty()) templates = List.of("<aqua>ᴀʀᴄʜɪᴠᴇᴅ ʙʏ <staff> · <date></aqua>",
                    "<muted>Reason: <reason></muted>", "<muted>Archive reference: <reference></muted>");
            templates.forEach(line -> rendered.add(messages.menuLegacy(line, audit)));
        }
        return List.copyOf(rendered);
    }

    private List<Integer> validSlots(final int size) {
        return MenuSlots.content(configurations.file(FILE).getIntegerList("content-slots"), size,
                java.util.Set.copyOf(MenuSlots.controls(configurations.file(FILE), size, CONTROLS).values()));
    }

    private void fill(final Inventory inventory) {
        if (!configurations.file(FILE).getBoolean("fill-unused-slots", false)) return;
        final ItemStack filler = configuredItem("filler", Material.BLACK_STAINED_GLASS_PANE, Map.of());
        for (int slot = 0; slot < inventory.getSize(); slot++) {
            inventory.setItem(slot, filler);
        }
    }

    private ItemStack configuredItem(final String key, final Material fallback, final Map<String, ?> values) {
        final ItemStack stack = new ItemStack(material(configurations.file(FILE)
                .getString(key + "-material", fallback.name()), fallback));
        final ItemMeta meta = stack.getItemMeta();
        meta.setDisplayName(messages.menuLegacy(configurations.file(FILE).getString(key + "-name", key), values));
        final List<String> lore = configurations.file(FILE).getStringList(key + "-lore");
        if (!lore.isEmpty()) {
            meta.setLore(lore.stream().map(line -> messages.menuLegacy(line, values)).toList());
        }
        stack.setItemMeta(meta);
        return stack;
    }

    private static String status(final PunishmentRecord record, final long now) {
        if (record.effectiveAt(now)) {
            return "ACTIVE";
        }
        if (record.revokedAtEpochMilli() > 0L) {
            return "REVOKED";
        }
        if (record.expiresAtEpochMilli() > 0L && record.expiresAtEpochMilli() <= now) {
            return "EXPIRED";
        }
        return "RECORDED";
    }

    private static String readable(final String value) {
        final String normalized = value.toLowerCase(Locale.ROOT).replace('_', ' ');
        return Character.toUpperCase(normalized.charAt(0)) + normalized.substring(1);
    }

    private static String name(final OfflinePlayer player) {
        return player.getName() == null ? player.getUniqueId().toString() : player.getName();
    }

    private static Material material(final String configured, final Material fallback) {
        final Material selected = Material.matchMaterial(configured == null ? "" : configured);
        return selected == null || !selected.isItem() ? fallback : selected;
    }

    private static int bounded(final int slot, final int size) {
        return Math.max(0, Math.min(size - 1, slot));
    }

    private static int normalizeSize(final int configured) {
        final int clamped = Math.max(27, Math.min(54, configured));
        return clamped - clamped % 9;
    }

    @EventHandler(ignoreCancelled = true)
    public void onClick(final InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof HistorySession session)) {
            return;
        }
        event.setCancelled(true);
        if (event.getWhoClicked() instanceof Player player) select(player, session, event.getRawSlot());
    }

    private void select(Player player, HistorySession session, int slot) {
        if (slot < 0 || slot >= session.inventory.getSize()) return;
        final Consumer<Player> action = session.actions.get(slot);
        if (action != null) {
            MenuTransitions.nextTick(messages, scheduler, player, session.inventory, () -> {
                MenuPresentation.close(messages, player);
                action.accept(player);
            });
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onDrag(final InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof HistorySession) {
            event.setCancelled(true);
        }
    }

    private static final class HistorySession implements InventoryHolder {
        private final Map<Integer, Consumer<Player>> actions = new LinkedHashMap<>();
        private Inventory inventory;

        private void action(final int slot, final Consumer<Player> action) {
            actions.put(slot, action);
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }
}
