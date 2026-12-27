package com.dravorax.essentialsdx.menu;

import com.dravorax.essentialsdx.command.CommandContext;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.economy.EconomyService;
import com.dravorax.essentialsdx.economy.SqlEconomyService;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.menu.dialog.DialogRenderer;
import com.dravorax.essentialsdx.menu.dialog.DialogSprite;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import com.dravorax.essentialsdx.user.UserStateService;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.RejectedExecutionException;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Statistic;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.profile.PlayerProfile;

/** Reads a profile on the subject's owner and presents it on the viewer's owner. */
public final class StatsMenuController implements Listener, AutoCloseable {
    public static final String CONFIG_FILE = "modules/stats/config.yml";
    public static final String MENU_FILE = "modules/stats/menu.yml";
    public static final String PERMISSION = "essentialsdx.command.stats";
    public static final String OTHERS_PERMISSION = "essentialsdx.command.stats.others";
    private static final String ECONOMY_FILE = "modules/economy/config.yml";
    private static final String BALANCE_OTHERS_PERMISSION = "essentialsdx.command.balance.others";
    private static final int MENU_SIZE = 45;
    private static final int PROFILE_SLOT = 4;
    private static final int CLOSE_SLOT = 40;
    private static final int DEFAULT_PENDING_READS = 128;
    private static final int MAX_PENDING_READS = 256;
    private static final List<Field> DEFAULT_FIELDS = List.of(Field.MONEY, Field.KILLS, Field.DEATHS, Field.PLAYTIME);
    private final ConfigurationManager configurations;
    private final MessageService messages;
    private final PlatformScheduler scheduler;
    private final EconomyService economy;
    private final java.util.function.BiFunction<UUID, String, BigDecimal> detachedBalance;
    private final UserStateService users;
    private final Set<UUID> pendingReads = new HashSet<>();
    private volatile boolean closed;

    public StatsMenuController(final ConfigurationManager configurations, final MessageService messages,
                               final PlatformScheduler scheduler, final EconomyService economy,
                               final UserStateService users) {
        this(configurations, messages, scheduler, economy, users, detachedReader(economy));
    }

    public StatsMenuController(final ConfigurationManager configurations, final MessageService messages,
                               final PlatformScheduler scheduler, final EconomyService economy,
                               final UserStateService users,
                               final java.util.function.BiFunction<UUID, String, BigDecimal> detachedBalance) {
        this.configurations = configurations;
        this.messages = messages;
        this.scheduler = scheduler;
        this.economy = economy;
        this.detachedBalance = detachedBalance;
        this.users = users;
    }

    private static java.util.function.BiFunction<UUID, String, BigDecimal> detachedReader(EconomyService economy) {
        if (economy instanceof SqlEconomyService sql) return sql::balance;
        return null;
    }

    public boolean command(final CommandContext context) {
        if (context.arguments().length > 1) {
            messages.send(context.sender(), "error.invalid-arguments", Map.of("usage", "/stats [player]"));
            return true;
        }
        context.player().ifPresent(player ->
                scheduler.runEntity(player, () -> open(player, context.argument(0)), () -> { }));
        return true;
    }

    public List<String> suggestions(final CommandContext context) {
        if (!(context.sender() instanceof Player viewer) || context.arguments().length > 1
                || !viewer.hasPermission(OTHERS_PERMISSION)) return List.of();
        return Bukkit.getOnlinePlayers().stream()
                .filter(target -> target == viewer || visible(viewer, target, target.getUniqueId()))
                .map(Player::getName).sorted(String.CASE_INSENSITIVE_ORDER).toList();
    }

    private void open(final Player viewer, final String name) {
        if (!allowed(viewer)) return;
        final boolean own = name.isEmpty() || viewer.getName().equalsIgnoreCase(name);
        if (!own && !viewer.hasPermission(OTHERS_PERMISSION)) {
            messages.send(viewer, "error.no-permission");
            return;
        }
        final Player subject = own ? viewer : Bukkit.getPlayerExact(name);
        if (subject == null || (!own && !visible(viewer, subject, subject.getUniqueId()))) {
            absent(viewer, name);
            return;
        }
        final Inventory current = MenuPresentation.currentInventory(messages, viewer);
        if (current != null && current.getHolder() instanceof Session prior && prior.loading) return;
        final long revision = configurations.revision();
        final List<Field> fields = fields(configurations.file(CONFIG_FILE));
        final var menu = configurations.file(MENU_FILE);
        final boolean maySeeBalance = own || viewer.hasPermission(BALANCE_OTHERS_PERMISSION);
        final boolean readBalance = fields.contains(Field.MONEY) && maySeeBalance && economy != null
                && configurations.file(ECONOMY_FILE).getBoolean("enabled", true);
        final var settings = new SnapshotSettings(revision, fields, menu.getBoolean("player-head-skin", true),
                menu.getString("unavailable-value", "Unavailable"), menu.getString("private-value", "Private"),
                maySeeBalance, readBalance);
        if (own && !(readBalance && detachedBalance != null)) {
            show(viewer, settings, capture(subject, settings), maySeeBalance);
            return;
        }
        final Session loading = loading(viewer);
        if (loading == null) return;
        final var request = new Read(viewer, subject, subject.getUniqueId(), loading, settings, name);
        if (own) read(request);
        else scheduler.runEntity(subject, () -> read(request), () -> complete(request, null));
    }

    private Session loading(final Player viewer) {
        final UUID viewerId = viewer.getUniqueId();
        if (!reserveRead(viewerId)) {
            messages.sendRaw(viewer, configurations.file(MENU_FILE).getString("busy-message",
                    "<orange>Statistics are busy. Try again shortly.</orange>"));
            return null;
        }
        final Session loading = new Session(viewerId, true);
        try {
            final var menu = configurations.file(MENU_FILE);
            loading.inventory = MenuPresentation.create(messages, loading, 27,
                    messages.menuLegacy(menu.getString("loading-title", "<title>Lᴏᴀᴅɪɴɢ Sᴛᴀᴛs</title>"), Map.of()), "stats-loading");
            loading.inventory.setItem(13, item(menu, "loading", Material.CLOCK,
                    "<aqua>Rᴇᴀᴅɪɴɢ Sᴛᴀᴛs</aqua>", List.of(), Map.of()));
            MenuPresentation.openReadOnly(messages, viewer, loading.inventory, List.of(13));
        } catch (RuntimeException failure) {
            settleRead(viewerId);
            throw failure;
        }
        if (MenuPresentation.currentInventory(messages, viewer) == loading.inventory) return loading;
        settleRead(viewerId);
        return null;
    }

    private Snapshot capture(final Player subject, final SnapshotSettings settings) {
        final var values = new EnumMap<Field, String>(Field.class);
        for (Field field : settings.fields) {
            if (field != Field.MONEY) values.put(field, statistic(subject, field, settings.unavailable));
        }
        if (settings.fields.contains(Field.MONEY)) {
            String money = settings.maySeeBalance ? settings.unavailable : settings.privateValue;
            // Vault and the YAML economy use the account owner's thread.
            if (settings.readBalance && detachedBalance == null) {
                money = formatBalance(() -> economy.balance(subject), settings.unavailable);
            }
            values.put(Field.MONEY, money);
        }
        PlayerProfile skin = null;
        if (settings.showSkin) {
            final PlayerProfile profile = subject.getPlayerProfile();
            if (profile.getTextures().getSkin() != null) skin = profile.clone();
        }
        return new Snapshot(subject.getName(), skin, values);
    }

    private void read(final Read request) {
        final var settings = request.settings;
        if (!request.subject.isOnline() || closed || configurations.revision() != settings.revision) {
            complete(request, null);
            return;
        }
        final Snapshot snapshot;
        try {
            snapshot = capture(request.subject, settings);
        } catch (RuntimeException unavailable) {
            complete(request, null);
            return;
        }
        if (!settings.readBalance || detachedBalance == null) {
            complete(request, snapshot);
            return;
        }
        try {
            scheduler.runAsync(() -> {
                final var values = new EnumMap<>(snapshot.values);
                values.put(Field.MONEY, formatBalance(() -> detachedBalance.apply(request.subjectId, snapshot.name),
                        settings.unavailable));
                complete(request, new Snapshot(snapshot.name, snapshot.skin, values));
            }, () -> complete(request, snapshot));
        } catch (RejectedExecutionException ignored) {
            // The scheduler has already run the rejection callback.
        }
    }

    private synchronized boolean reserveRead(final UUID viewerId) {
        final int limit = Math.clamp(configurations.file(CONFIG_FILE).getInt("maximum-pending-reads",
                DEFAULT_PENDING_READS), 1, MAX_PENDING_READS);
        return !closed && pendingReads.size() < limit && pendingReads.add(viewerId);
    }

    private synchronized void settleRead(final UUID viewerId) {
        pendingReads.remove(viewerId);
    }

    private void complete(final Read request, final Snapshot snapshot) {
        settleRead(request.loading.owner);
        final Player viewer = request.viewer;
        scheduler.runEntity(viewer, () -> {
            if (!viewer.isOnline() || MenuPresentation.currentInventory(messages, viewer) != request.loading.inventory) return;
            final boolean others = viewer != request.subject;
            if (!allowed(viewer) || configurations.revision() != request.settings.revision) {
                MenuPresentation.close(messages, viewer);
                return;
            }
            if (others && !viewer.hasPermission(OTHERS_PERMISSION)) {
                MenuPresentation.close(messages, viewer);
                messages.send(viewer, "error.no-permission");
                return;
            }
            if (snapshot == null || (others && !visible(viewer, request.subject, request.subjectId))) {
                MenuPresentation.close(messages, viewer);
                absent(viewer, request.name.isEmpty() ? viewer.getName() : request.name);
                return;
            }
            show(viewer, request.settings, snapshot, !others || viewer.hasPermission(BALANCE_OTHERS_PERMISSION));
        }, () -> { });
    }

    private boolean visible(final Player viewer, final Player subject, final UUID subjectId) {
        return Bukkit.getPlayer(subjectId) == subject && viewer.canSee(subject)
                && (!users.vanishProtected(subjectId) || viewer.hasPermission("essentialsdx.vanish.see"));
    }

    private void absent(final Player viewer, final String name) {
        messages.send(viewer, "error.player-not-found", Map.of("player", name));
    }

    private boolean allowed(final Player player) {
        final ConfigurationSection config = configurations.file(CONFIG_FILE);
        return !closed && player.isOnline() && player.hasPermission(PERMISSION)
                && config.getBoolean("enabled", true) && config.getBoolean("commands.stats", true);
    }

    private String formatBalance(final java.util.function.Supplier<BigDecimal> read, final String unavailable) {
        try {
            final BigDecimal balance = read.get();
            if (balance != null) {
                final String text = economy.format(balance);
                if (text != null && !text.isBlank()) return text;
            }
        } catch (RuntimeException unavailableStorage) {
            // Keep the other fields visible during a provider outage.
        }
        return unavailable;
    }

    private void show(final Player player, final SnapshotSettings settings, final Snapshot snapshot,
                      final boolean maySeeBalance) {
        if (!allowed(player) || configurations.revision() != settings.revision) return;
        final var config = configurations.file(MENU_FILE);
        final Map<String, ?> profileValues = Map.of("player", snapshot.name);
        final Session session = new Session(player.getUniqueId(), false);
        final String title = player.getName().equals(snapshot.name)
                ? config.getString("title", "<title><bold>ʏᴏᴜʀ sᴛᴀᴛs</bold> · </title><body><player></body>")
                : config.getString("other-title", "<title><bold>Pʟᴀʏᴇʀ Sᴛᴀᴛs</bold> · </title><body><player></body>");
        final Inventory inventory = MenuPresentation.create(messages, session, MENU_SIZE,
                messages.menuLegacy(title, profileValues), "stats");
        session.inventory = inventory;
        final ItemStack portrait = item(config, "profile", Material.PLAYER_HEAD,
                "<aqua><bold><player></bold></aqua>", List.of(), profileValues);
        if (snapshot.skin != null && portrait.getItemMeta() instanceof SkullMeta skull) {
            skull.setOwnerProfile(snapshot.skin);
            portrait.setItemMeta(skull);
        }
        inventory.setItem(PROFILE_SLOT, portrait);
        final List<Field> fields = settings.fields;
        final List<Integer> slots = MenuSlots.centered(fields.size(), MENU_SIZE);
        final List<Integer> facts = new ArrayList<>(fields.size() + 1);
        facts.add(PROFILE_SLOT);
        for (int index = 0; index < fields.size(); index++) {
            final Field field = fields.get(index);
            final int slot = slots.get(index);
            final String value = field == Field.MONEY && !maySeeBalance
                    ? settings.privateValue : snapshot.values.get(field);
            inventory.setItem(slot, item(config, field.key, field.icon, "<aqua><bold>" + field.label + "</bold></aqua>",
                    List.of("<lime><bold><value></bold></lime>"),
                    Map.of("player", snapshot.name, "value", value)));
            facts.add(slot);
        }
        inventory.setItem(CLOSE_SLOT, item(config, "close", Material.LIGHT_GRAY_DYE,
                "<muted><bold>Cʟᴏsᴇ</bold></muted>", List.of(), Map.of()));
        if (!MenuPresentation.usesDialog(messages, "stats")
                || !openDialog(player, session, settings, snapshot, maySeeBalance, portrait, slots)) {
            MenuPresentation.openReadOnly(messages, player, inventory, facts);
        }
        messages.sound(player, "menu-open", 0.35f, 1.2f);
    }

    private boolean openDialog(Player player, Session session, SnapshotSettings settings, Snapshot snapshot,
                               boolean maySeeBalance, ItemStack portrait, List<Integer> slots) {
        var menu = configurations.file(MENU_FILE);
        var lines = new ArrayList<DialogRenderer.Line>();
        var heading = MenuPresentation.dialogText(messages, menu.getString("dialog-profile", "<bold><player></bold>"),
                Map.of("player", snapshot.name));
        var format = menu.getString("dialog-row", "<muted><field></muted>  ·  <body><value></body>");
        for (int index = 0; index < settings.fields.size(); index++) {
            var field = settings.fields.get(index);
            var item = session.inventory.getItem(slots.get(index));
            if (item == null) continue;
            String baseLabel = org.bukkit.ChatColor.stripColor(item.getItemMeta().getDisplayName());
            var dialogSlots = configurations.file("config.yml").getConfigurationSection("gui.menus.stats.dialog.slots");
            String label = dialogSlots == null ? baseLabel : org.bukkit.ChatColor.stripColor(messages.menuLegacy(
                    dialogSlots.getString(slots.get(index) + ".label", baseLabel), Map.of()));
            var value = field == Field.MONEY && !maySeeBalance ? settings.privateValue : snapshot.values.get(field);
            lines.add(new DialogRenderer.Line(MenuPresentation.dialogText(messages, format,
                    Map.of("field", label, "value", value)), DialogSprite.of(item.getType())));
        }
        var layout = new DialogRenderer.View(heading, lines, List.of(new DialogRenderer.Preview(portrait, heading)),
                List.of(), null, 1, true, new DialogRenderer.Button("close",
                        MenuPresentation.dialogText(messages, menu.getString("close-name", "Cʟᴏsᴇ"), Map.of()), null));
        return MenuPresentation.openGrid(messages, player, session.inventory, layout, (action, value) -> {
            if (action.equals("close")) MenuPresentation.close(messages, player);
        });
    }

    private ItemStack item(final ConfigurationSection menu, final String key, final Material material,
                           final String name, final List<String> lore, final Map<String, ?> values) {
        return MenuItems.configured(menu, key, material, name, lore, messages, values);
    }

    @EventHandler
    public void click(final InventoryClickEvent event) {
        final Inventory inventory = event.getView().getTopInventory();
        if (!(inventory.getHolder() instanceof Session session)) return;
        event.setCancelled(true);
        if (session.loading || event.getRawSlot() != CLOSE_SLOT || event.getClick() != ClickType.LEFT
                || !(event.getWhoClicked() instanceof Player player) || !session.owner.equals(player.getUniqueId())) return;
        MenuTransitions.nextTick(messages, scheduler, player, inventory, () -> MenuPresentation.close(messages, player));
    }

    @EventHandler
    public void drag(final InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof Session) event.setCancelled(true);
    }

    @Override
    public synchronized void close() {
        closed = true;
        pendingReads.clear();
    }

    private record SnapshotSettings(long revision, List<Field> fields, boolean showSkin, String unavailable,
                                    String privateValue, boolean maySeeBalance, boolean readBalance) { }

    private record Snapshot(String name, PlayerProfile skin, EnumMap<Field, String> values) { }

    private record Read(Player viewer, Player subject, UUID subjectId, Session loading,
                        SnapshotSettings settings, String name) { }

    static List<Field> fields(final ConfigurationSection config) {
        if (!config.isSet("fields")) return DEFAULT_FIELDS;
        final var fields = new LinkedHashSet<Field>();
        for (String key : config.getStringList("fields")) {
            final Field field = field(key);
            if (field != null) fields.add(field);
        }
        return List.copyOf(fields);
    }

    private static Field field(final String key) {
        for (Field field : Field.values()) {
            if (field.key.equals(key)) return field;
        }
        return null;
    }

    /** Folded into configuration validation so owners get a file/key before a reload is applied. */
    public static List<String> validate(final ConfigurationSection config) {
        if (config == null) return List.of();
        final List<String> errors = new ArrayList<>();
        if (config.isSet("maximum-pending-reads") && (!config.isInt("maximum-pending-reads")
                || config.getInt("maximum-pending-reads") < 1
                || config.getInt("maximum-pending-reads") > MAX_PENDING_READS)) {
            errors.add(CONFIG_FILE + ": maximum-pending-reads must be an integer from 1 to " + MAX_PENDING_READS + ".");
        }
        if (!config.isSet("fields")) return List.copyOf(errors);
        if (!config.isList("fields")) {
            errors.add(CONFIG_FILE + ": fields must be a YAML list.");
            return List.copyOf(errors);
        }
        final var seen = new LinkedHashSet<Field>();
        for (Object raw : config.getList("fields", List.of())) {
            final Field field = raw instanceof String key ? field(key) : null;
            if (field == null) {
                errors.add(CONFIG_FILE + ": fields contains an unknown statistic. "
                        + "Use money, kills, deaths, playtime, mob-kills, or distance-walked.");
                break;
            }
            if (!seen.add(field)) errors.add(CONFIG_FILE + ": fields repeats " + field.key);
        }
        return List.copyOf(errors);
    }

    static String statistic(final Player player, final Field field, final String unavailable) {
        try {
            final int value = Math.max(0, player.getStatistic(field.statistic));
            return switch (field) {
                case PLAYTIME -> playtime(value);
                case DISTANCE_WALKED -> value >= 100_000
                        ? String.format(Locale.ROOT, "%.1f km", value / 100_000.0)
                        : String.format(Locale.ROOT, "%.1f m", value / 100.0);
                default -> String.format(Locale.US, "%,d", value);
            };
        } catch (IllegalArgumentException unavailableStatistic) {
            return unavailable;
        }
    }

    static String playtime(final int ticks) {
        final int seconds = Math.max(0, ticks) / 20;
        final int days = seconds / 86_400;
        final int hours = seconds / 3_600 % 24;
        final int minutes = seconds / 60 % 60;
        if (days > 0) return days + "d " + hours + "h";
        if (hours > 0) return hours + "h " + minutes + "m";
        if (minutes > 0) return minutes + "m " + seconds % 60 + "s";
        return seconds + "s";
    }

    enum Field {
        MONEY("money", "Bᴀʟᴀɴᴄᴇ", Material.GOLD_INGOT, null),
        KILLS("kills", "Pʟᴀʏᴇʀ Kɪʟʟs", Material.IRON_SWORD, Statistic.PLAYER_KILLS),
        DEATHS("deaths", "Dᴇᴀᴛʜs", Material.WITHER_SKELETON_SKULL, Statistic.DEATHS),
        PLAYTIME("playtime", "Pʟᴀʏᴛɪᴍᴇ", Material.CLOCK, Statistic.PLAY_ONE_MINUTE),
        MOB_KILLS("mob-kills", "Mᴏʙ Kɪʟʟs", Material.BONE, Statistic.MOB_KILLS),
        DISTANCE_WALKED("distance-walked", "Dɪsᴛᴀɴᴄᴇ Wᴀʟᴋᴇᴅ", Material.LEATHER_BOOTS, Statistic.WALK_ONE_CM);

        private final String key;
        private final String label;
        private final Material icon;
        private final Statistic statistic;

        Field(final String key, final String label, final Material icon, final Statistic statistic) {
            this.key = key;
            this.label = label;
            this.icon = icon;
            this.statistic = statistic;
        }
    }

    private static final class Session implements InventoryHolder {
        private final UUID owner;
        private final boolean loading;
        private Inventory inventory;

        Session(final UUID owner, final boolean loading) {
            this.owner = owner;
            this.loading = loading;
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }
}
