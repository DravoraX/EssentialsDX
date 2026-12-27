package com.dravorax.essentialsdx.menu;

import com.dravorax.essentialsdx.command.CommandContext;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.economy.EconomyService;
import com.dravorax.essentialsdx.leaderboard.LeaderboardMetric;
import com.dravorax.essentialsdx.leaderboard.RankedActivity;
import com.dravorax.essentialsdx.menu.dialog.DialogRenderer;
import com.dravorax.essentialsdx.menu.dialog.DialogSprite;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiFunction;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerStatisticIncrementEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;

public final class LeaderboardMenuController implements Listener, AutoCloseable {
    public static final String CONFIG = "modules/leaderboards/config.yml";
    public static final String MENU = "modules/leaderboards/menu.yml";
    public static final String PERMISSION = "essentialsdx.command.leaderboards";
    private static final String HOME = "leaderboards";
    private static final String RANKS = "leaderboard-ranks";
    private static final String ECONOMY = "modules/economy/config.yml";
    private static final List<Integer> CATEGORY_SLOTS = List.of(10, 11, 12, 13, 14, 15, 16);
    private static final List<Integer> RANK_SLOTS = List.of(10, 11, 12, 13, 14, 15, 16, 19, 20, 21, 22, 23, 24, 25);
    private final ConfigurationManager configurations;
    private final MessageService messages;
    private final PlatformScheduler scheduler;
    private final EconomyService economy;
    private final BiFunction<LeaderboardMetric, Integer, List<RankedActivity>> rankings;
    private final StatRecorder recorder;
    private final Map<LeaderboardMetric, Refresh> cache = new ConcurrentHashMap<>();
    private final Semaphore pendingDisplays = new Semaphore(128);
    private volatile boolean closed;

    public LeaderboardMenuController(ConfigurationManager configurations, MessageService messages,
                                     PlatformScheduler scheduler, EconomyService economy,
                                     BiFunction<LeaderboardMetric, Integer, List<RankedActivity>> rankings,
                                     StatRecorder recorder) {
        this.configurations = configurations;
        this.messages = messages;
        this.scheduler = scheduler;
        this.economy = economy;
        this.rankings = rankings;
        this.recorder = recorder;
    }

    public boolean command(CommandContext context) {
        if (!(context.sender() instanceof Player player)) {
            messages.sendRaw(context.sender(), "<body>Open the leaderboard in game.</body>");
            return true;
        }
        if (!allowed(player)) return true;
        var args = context.arguments();
        if (args.length == 0) {
            openCategories(player);
        } else if (args.length == 1) {
            var metric = LeaderboardMetric.named(args[0]);
            if (metric != null && enabled(metric)) openRanking(player, metric);
            else tell(player, "unavailable", "<body>That leaderboard is unavailable.</body>");
        } else {
            tell(player, "usage", "<body>Use /leaderboards [category].</body>");
        }
        return true;
    }

    public List<String> suggestions(CommandContext context) {
        if (context.arguments().length > 1) return List.of();
        String prefix = context.arguments().length == 0 ? "" : context.arguments()[0].toLowerCase(java.util.Locale.ROOT);
        return java.util.Arrays.stream(LeaderboardMetric.values()).filter(this::enabled)
                .map(LeaderboardMetric::key).filter(key -> key.startsWith(prefix)).toList();
    }

    private boolean allowed(Player player) {
        if (closed || !player.isOnline() || !player.hasPermission(PERMISSION)) return false;
        var config = configurations.file(CONFIG);
        return config.getBoolean("enabled", true) && config.getBoolean("commands.leaderboards", true);
    }

    private boolean enabled(LeaderboardMetric metric) {
        return configurations.file(CONFIG).getBoolean("categories." + metric.key(), true)
                && (metric != LeaderboardMetric.MONEY || configurations.file(ECONOMY).getBoolean("enabled", true));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onStatistic(PlayerStatisticIncrementEvent event) {
        var metric = LeaderboardMetric.tracked(event.getStatistic());
        if (closed || metric == null) return;
        var config = configurations.file(CONFIG);
        if (config.getBoolean("enabled", true) && config.getBoolean("categories." + metric.key(), true)) {
            long delta = (long) event.getNewValue() - event.getPreviousValue();
            if (delta > 0) recorder.record(event.getPlayer().getUniqueId(), metric, delta);
        }
    }

    private void openCategories(Player player) {
        var session = screen(player, 36, HOME, "title", "Lᴇᴀᴅᴇʀʙᴏᴀʀᴅs", Map.of());
        var buttons = new ArrayList<DialogRenderer.Button>();
        int index = 0;
        for (var metric : LeaderboardMetric.values()) {
            if (!enabled(metric)) continue;
            int slot = CATEGORY_SLOTS.get(index++);
            var item = icon("categories." + metric.key(), metric.icon(), metric.label(), List.of("Vɪᴇᴡ ʀᴀɴᴋɪɴɢs"), Map.of());
            session.inventory.setItem(slot, item);
            session.actions.put(slot, () -> openRanking(player, metric));
            buttons.add(button(slot, item));
        }
        if (buttons.isEmpty()) session.inventory.setItem(13, empty());
        var close = control(session, 31, "close", Material.BARRIER, "Cʟᴏsᴇ", () -> MenuPresentation.close(messages, player));
        show(player, session, List.of(), buttons, close);
    }

    private void openRanking(Player player, LeaderboardMetric metric) {
        if (!enabled(metric) || !allowed(player)) return;
        var config = configurations.file(CONFIG);
        long revision = configurations.revision();
        long now = System.nanoTime();
        int limit = Math.clamp(config.getInt("rows", 50), 1, 100);
        long lifetime = TimeUnit.SECONDS.toNanos(Math.clamp(config.getInt("cache-seconds", 30), 5, 300));
        var request = cache.compute(metric, (key, old) -> {
            // One active read per category, including while a config reload takes effect.
            if (old != null && (!old.result.isDone() || old.revision == revision && now - old.expires < 0)) return old;
            return new Refresh(revision);
        });
        if (request.revision != revision) {
            tell(player, "refreshing", "<body>A previous refresh is finishing. Try again shortly.</body>");
            return;
        }
        var current = MenuPresentation.currentInventory(messages, player);
        if (current != null && current.getHolder() instanceof Session prior && prior.loading == metric) return;
        var loading = screen(player, 27, RANKS, "loading-title", "Lᴏᴀᴅɪɴɢ Rᴀɴᴋɪɴɢs", Map.of());
        loading.loading = metric;
        loading.inventory.setItem(13, icon("loading", Material.CLOCK, "Lᴏᴀᴅɪɴɢ…", List.of(), Map.of()));
        if (request.started.compareAndSet(false, true)) {
            Runnable read = () -> {
                try {
                    if (closed) throw new IllegalStateException("Leaderboard closed");
                    var rows = load(metric, limit);
                    request.expires = System.nanoTime() + lifetime;
                    request.result.complete(rows);
                } catch (RuntimeException failure) {
                    request.result.completeExceptionally(failure);
                    cache.remove(metric, request);
                }
            };
            if (metric != LeaderboardMetric.MONEY || economy.requiresAsyncLeaderboard()) {
                scheduler.runAsync(read, () -> {
                    request.result.completeExceptionally(new IllegalStateException("Leaderboard scheduler unavailable"));
                    cache.remove(metric, request);
                });
            } else {
                read.run();
            }
        }
        if (request.result.isDone()) {
            complete(player, metric, revision, request.result);
            return;
        }
        if (!pendingDisplays.tryAcquire()) {
            tell(player, "refreshing", "<body>Rankings are refreshing. Try again shortly.</body>");
            return;
        }
        try {
            MenuPresentation.openReadOnly(messages, player, loading.inventory, List.of(13));
        } catch (RuntimeException failure) {
            pendingDisplays.release();
            throw failure;
        }
        request.result.whenComplete((rows, failure) -> {
            pendingDisplays.release();
            scheduler.runEntity(player, () -> {
                if (valid(player, loading)) complete(player, metric, revision, request.result);
            }, () -> { });
        });
    }

    private List<Row> load(LeaderboardMetric metric, int limit) {
        if (metric == LeaderboardMetric.MONEY) {
            return BalanceTopMenuController.snapshot(economy.top(limit), limit).stream()
                    .map(entry -> new Row(entry.playerName() == null ? entry.playerId().toString() : entry.playerName(),
                            economy.format(entry.balance()))).toList();
        }
        return rankings.apply(metric, limit).stream().map(row -> new Row(row.name(), metric == LeaderboardMetric.PLAYTIME
                ? time(row.value()) : Long.toString(row.value()))).toList();
    }

    private void complete(Player player, LeaderboardMetric metric, long revision, CompletableFuture<List<Row>> result) {
        if (!allowed(player) || !enabled(metric) || revision != configurations.revision()) return;
        if (result.isCompletedExceptionally()) {
            openCategories(player);
            tell(player, "failed", "<body>Rankings could not be loaded. Try again shortly.</body>");
            return;
        }
        openPage(player, metric, result.join(), 0);
    }

    private void openPage(Player player, LeaderboardMetric metric, List<Row> rows, int page) {
        boolean dialog = MenuPresentation.usesDialog(messages, RANKS);
        int capacity = dialog ? Math.clamp(menu().getInt("dialog-page-size", 8), 1, 12) : RANK_SLOTS.size();
        int pages = Math.max(1, (rows.size() + capacity - 1) / capacity);
        String label = menu().getString("categories." + metric.key() + "-name", metric.label());
        var session = screen(player, 45, RANKS, "rank-title", "Rᴀɴᴋɪɴɢs", Map.of("page", page + 1, "pages", pages));
        session.inventory.setItem(4, icon("categories." + metric.key(), metric.icon(), metric.label(), List.of(), Map.of()));
        var lines = new ArrayList<DialogRenderer.Line>();
        lines.add(line(label, Map.of(), DialogSprite.of(session.inventory.getItem(4).getType())));
        int first = page * capacity;
        for (int i = first; i < Math.min(rows.size(), first + capacity); i++) {
            var row = rows.get(i);
            var values = Map.of("position", i + 1, "player", row.name, "value", row.value);
            var material = i == 0 ? Material.GOLD_INGOT : Material.PAPER;
            session.inventory.setItem(RANK_SLOTS.get(i - first), icon("entry", material, "#<position>  <player>",
                    List.of("<value>"), values));
            lines.add(line(menu().getString("dialog-row", "#<position>  <player>  ·  <value>"), values, null));
        }
        if (rows.isEmpty()) {
            session.inventory.setItem(22, empty());
            lines.add(line(menu().getString("empty-name", "Nᴏ ʀᴀɴᴋᴇᴅ ᴘʟᴀʏᴇʀs ʏᴇᴛ"), Map.of(), null));
        }
        var buttons = new ArrayList<DialogRenderer.Button>();
        if (page > 0) buttons.add(control(session, 36, "previous", Material.ARROW, "Pʀᴇᴠɪᴏᴜs", () -> openPage(player, metric, rows, page - 1)));
        if (page + 1 < pages) buttons.add(control(session, 44, "next", Material.ARROW, "Nᴇxᴛ", () -> openPage(player, metric, rows, page + 1)));
        var back = control(session, 40, "back", Material.COMPASS, "Bᴀᴄᴋ ᴛᴏ Cᴀᴛᴇɢᴏʀɪᴇs", () -> openCategories(player));
        show(player, session, lines, buttons, back);
    }

    private Session screen(Player viewer, int size, String id, String title, String fallback, Map<String, ?> values) {
        var session = new Session(viewer.getUniqueId(), configurations.revision());
        session.inventory = MenuPresentation.create(messages, session, size,
                messages.menuLegacy(menu().getString(title, fallback), values), id);
        return session;
    }

    private void show(Player player, Session session, List<DialogRenderer.Line> lines,
                      List<DialogRenderer.Button> buttons, DialogRenderer.Button exit) {
        List<DialogRenderer.Line> body = lines.isEmpty() && buttons.isEmpty()
                ? List.of(line(menu().getString("empty-name", "Nᴏ ʀᴀɴᴋᴇᴅ ᴘʟᴀʏᴇʀs ʏᴇᴛ"), Map.of(), null)) : lines;
        var view = new DialogRenderer.View(net.kyori.adventure.text.Component.empty(), body, List.of(), buttons,
                null, buttons.size() > 1 ? 2 : 1, true, exit);
        if (!MenuPresentation.openGrid(messages, player, session.inventory, view,
                (action, value) -> select(player, session, Integer.parseInt(action)))) {
            MenuPresentation.open(messages, player, session.inventory, List.copyOf(session.actions.keySet()),
                    (slot, click) -> { if (click == ClickType.LEFT || click == ClickType.RIGHT) select(player, session, slot); });
        }
    }

    private DialogRenderer.Button control(Session session, int slot, String key, Material icon, String label, Runnable action) {
        var item = icon(key, icon, label, List.of(), Map.of());
        session.inventory.setItem(slot, item);
        session.actions.put(slot, action);
        return button(slot, item);
    }

    private DialogRenderer.Button button(int slot, ItemStack item) {
        var meta = item.getItemMeta();
        var serializer = net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer.legacySection();
        var tips = meta.getLore();
        return new DialogRenderer.Button(Integer.toString(slot), serializer.deserialize(meta.getDisplayName()),
                tips == null || tips.isEmpty() ? null : serializer.deserialize(String.join("\n", tips)), DialogSprite.of(item.getType()));
    }

    private DialogRenderer.Line line(String text, Map<String, ?> values, DialogSprite icon) {
        return new DialogRenderer.Line(MenuPresentation.dialogText(messages, text, values), icon);
    }

    private ItemStack empty() { return icon("empty", Material.PAPER, "Nᴏ ʀᴀɴᴋᴇᴅ ᴘʟᴀʏᴇʀs ʏᴇᴛ", List.of(), Map.of()); }

    private ItemStack icon(String key, Material icon, String label, List<String> lore, Map<String, ?> values) {
        return MenuItems.configured(menu(), key, icon, label, lore, messages, values);
    }

    private void tell(Player player, String key, String fallback) {
        messages.sendRaw(player, menu().getString("messages." + key, fallback), Map.of());
    }

    private ConfigurationSection menu() { return configurations.file(MENU); }

    private boolean valid(Player player, Session session) {
        return allowed(player) && session.viewer.equals(player.getUniqueId()) && session.revision == configurations.revision()
                && MenuPresentation.currentInventory(messages, player) == session.inventory;
    }

    private void select(Player player, Session session, int slot) {
        Runnable action = session.actions.get(slot);
        if (action == null || !valid(player, session)) return;
        MenuTransitions.nextTick(messages, scheduler, player, session.inventory, () -> {
            if (valid(player, session)) action.run();
        });
    }

    @EventHandler public void onClick(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof Session session)) return;
        event.setCancelled(true);
        if (event.getWhoClicked() instanceof Player player && (event.getClick() == ClickType.LEFT || event.getClick() == ClickType.RIGHT)) {
            select(player, session, event.getRawSlot());
        }
    }

    @EventHandler public void onDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof Session) event.setCancelled(true);
    }

    private static String time(long millis) {
        var elapsed = Duration.ofMillis(millis);
        if (elapsed.toDays() > 0) return elapsed.toDays() + "d " + elapsed.toHoursPart() + "h";
        if (elapsed.toHours() > 0) return elapsed.toHours() + "h " + elapsed.toMinutesPart() + "m";
        return elapsed.toMinutes() > 0 ? elapsed.toMinutes() + "m " + elapsed.toSecondsPart() + "s" : elapsed.toSeconds() + "s";
    }

    @Override public void close() { closed = true; cache.clear(); }

    @FunctionalInterface public interface StatRecorder {
        void record(UUID player, LeaderboardMetric metric, long delta);
    }

    private record Row(String name, String value) { }

    private static final class Refresh {
        final long revision;
        final AtomicBoolean started = new AtomicBoolean();
        final CompletableFuture<List<Row>> result = new CompletableFuture<>();
        volatile long expires;
        Refresh(long revision) { this.revision = revision; }
    }

    private static final class Session implements InventoryHolder {
        final UUID viewer;
        final long revision;
        final Map<Integer, Runnable> actions = new LinkedHashMap<>();
        LeaderboardMetric loading;
        Inventory inventory;
        Session(UUID viewer, long revision) { this.viewer = viewer; this.revision = revision; }
        @Override public Inventory getInventory() { return inventory; }
    }
}
