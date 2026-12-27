package com.dravorax.essentialsdx.menu;

import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.menu.dialog.DialogRenderer;
import com.dravorax.essentialsdx.menu.dialog.DialogSprite;
import com.dravorax.essentialsdx.menu.dialog.SpigotDialogRenderer;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.messaging.SmallCaps;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.plugin.java.JavaPlugin;

/** One owner-selected presentation for each read-only or button-driven menu. */
public final class MenuPresentation implements Listener, AutoCloseable {
    private static final LegacyComponentSerializer LEGACY = LegacyComponentSerializer.legacySection();
    private static final String INVENTORY_CLICK_HINTS = "left[ -]click|right[ -]click|^click (?:to|this) ";
    private static final Pattern CLICK_HINT = Pattern.compile(INVENTORY_CLICK_HINTS + "|" + SmallCaps.text(INVENTORY_CLICK_HINTS));
    private static final int MAX_MENU_TEXT = 140;
    private static final int MAX_DETAIL_TEXT = 360;
    private static final int MAX_DETAIL_LINES = 12;
    private final ConfigurationManager configs;
    private final PlatformScheduler scheduler;
    private final DialogRenderer renderer;
    private final SpigotDialogRenderer spigot;
    private final Map<Inventory, Screen> screens = Collections.synchronizedMap(new WeakHashMap<>());
    private final Map<UUID, Session> sessions = new ConcurrentHashMap<>();
    private volatile boolean closed;

    @FunctionalInterface public interface ClickHandler {
        void click(int slot, ClickType click);
    }

    private record Entry(int slot, ClickType click, Component label, List<Component> details,
                         DialogSprite sprite, DialogRenderer.Preview preview) { }
    private record Screen(String id, String title) { }
    private record Menu(String id, WeakReference<Player> owner, Inventory baseline, Inventory inventory, Component title,
                        List<Entry> entries, ClickHandler handler, Runnable dismissed, long revision,
                        int pageSize, int columns) { }
    private record TextForm(Component title, DialogRenderer.TextInput input, Component submit, Consumer<String> action) { }

    private static final class Session {
        final Menu menu;
        final int page;
        final TextForm form;
        final BiConsumer<String, String> grid;

        Session(Menu menu, int page) {
            this(menu, page, null);
        }

        Session(Menu menu, int page, TextForm form) {
            this(menu, page, form, null);
        }

        Session(Menu menu, int page, TextForm form, BiConsumer<String, String> grid) {
            this.menu = menu;
            this.page = page;
            this.form = form;
            this.grid = grid;
        }
    }

    public MenuPresentation(ConfigurationManager configs, PlatformScheduler scheduler, JavaPlugin plugin) {
        this.configs = configs;
        this.scheduler = scheduler;
        this.renderer = DialogRenderer.install(plugin);
        this.spigot = renderer.available() ? null : SpigotDialogRenderer.install(plugin);
    }

    public static Inventory create(MessageService messages, InventoryHolder holder, int size, String title) {
        return create(messages, holder, size, title, "default");
    }

    public static Inventory create(MessageService messages, InventoryHolder holder, int size, String title, String id) {
        MenuPresentation presentation = messages.menuPresentation();
        String inventoryTitle = presentation == null ? title : presentation.configured(
                messages, id, "inventory.title", title);
        Inventory inventory = Bukkit.createInventory(holder, size, presentation == null ? inventoryTitle : ChatColor.stripColor(inventoryTitle));
        if (presentation != null && inventory != null) presentation.screens.put(inventory, new Screen(id, title));
        return inventory;
    }

    public static void open(MessageService messages, Player player, Inventory inventory,
                            Collection<Integer> slots, ClickHandler handler) {
        open(messages, player, inventory, slots, Map.of(), handler);
    }

    public static void open(MessageService messages, Player player, Inventory inventory,
                            Collection<Integer> slots, Map<Integer, String> secondary, ClickHandler handler) {
        open(messages, player, inventory, slots, secondary, null, handler);
    }

    public static void open(MessageService messages, Player player, Inventory inventory, Collection<Integer> slots,
                            Map<Integer, String> secondary, Collection<Integer> factSlots, ClickHandler handler) {
        open(messages, player, inventory, slots, secondary, factSlots, handler, () -> { });
    }

    public static void open(MessageService messages, Player player, Inventory inventory, Collection<Integer> slots,
                            Map<Integer, String> secondary, Collection<Integer> factSlots, ClickHandler handler, Runnable dismissed) {
        MenuPresentation presentation = messages.menuPresentation();
        Screen screen = presentation == null ? null : presentation.screens.get(inventory);
        if (screen != null && presentation.dialogSelected(screen.id)) {
            presentation.present(messages, player, inventory, screen, slots, secondary, factSlots, handler, dismissed);
            return;
        }
        openItemMenu(messages, player, inventory);
    }

    public static void openReadOnly(MessageService messages, Player player, Inventory inventory,
                                    Collection<Integer> factSlots) {
        open(messages, player, inventory, List.of(), Map.of(), factSlots, (slot, click) -> { });
    }

    public static void openItemMenu(MessageService messages, Player player, Inventory inventory) {
        MenuPresentation presentation = messages.menuPresentation();
        if (presentation != null) {
            presentation.dismiss(player, true);
            Screen screen = presentation.screens.get(inventory);
            if (screen != null) presentation.applyInventoryText(messages, inventory, screen.id);
        }
        player.openInventory(inventory);
    }

    public static Inventory currentInventory(MessageService messages, Player player) {
        var view = player.getOpenInventory();
        var actual = view == null ? null : view.getTopInventory();
        MenuPresentation presentation = messages.menuPresentation();
        Session session = presentation == null ? null : presentation.sessions.get(player.getUniqueId());
        return session != null && session.menu.owner.get() == player && session.menu.baseline == actual
                ? session.menu.inventory : actual;
    }

    public static void close(MessageService messages, Player player) {
        MenuPresentation presentation = messages.menuPresentation();
        if (presentation == null || !presentation.dismiss(player, true)) player.closeInventory();
    }

    public static boolean prompt(MessageService messages, Player player, String title, String label,
                                 String submit, int maxLength, Consumer<String> action) {
        MenuPresentation presentation = messages.menuPresentation();
        if (presentation == null) return false;
        Session source = presentation.sessions.get(player.getUniqueId());
        if (source == null || !presentation.dialogSelected(source.menu.id) || source.menu.owner.get() != player
                || source.menu.inventory != currentInventory(messages, player)) return false;
        var form = new TextForm(fromLegacy(title),
                new DialogRenderer.TextInput(Component.text(SmallCaps.text(label)), "", maxLength), Component.text(SmallCaps.text(submit)), action);
        boolean opened = presentation.showForm(player, new Session(source.menu, source.page, form));
        if (!opened) {
            presentation.clearRenderer(player);
            source.menu.dismissed.run();
        }
        return opened;
    }

    public static boolean usesDialog(MessageService messages, String id) {
        MenuPresentation presentation = messages.menuPresentation();
        return presentation != null && presentation.dialogSelected(id);
    }

    static boolean openGrid(MessageService messages, Player player, Inventory inventory,
                            DialogRenderer.View grid, BiConsumer<String, String> action) {
        var presentation = messages.menuPresentation();
        Screen screen = presentation == null ? null : presentation.screens.get(inventory);
        if (screen == null || !presentation.dialogSelected(screen.id)) return false;

        var configuration = presentation.configs.file("config.yml");
        int columns = Math.clamp(configuration.getInt("gui.menus." + screen.id + ".dialog.columns", grid.columns()), 1, 4);
        Component title = fromLegacy(presentation.configured(messages, screen.id, "dialog.title", screen.title));
        var menu = new Menu(screen.id, new WeakReference<>(player), presentation.prepareBaseline(player),
                inventory, title, List.of(), null, () -> { }, presentation.configs.revision(), 0, columns);
        var view = new DialogRenderer.View(title, grid.lines(), grid.previews(), grid.buttons(),
                grid.input(), columns, grid.canCloseWithEscape(), grid.exit());
        var session = new Session(menu, 0, null, action);
        if (presentation.display(player, session, view)) return true;
        presentation.clearRenderer(player);
        return false;
    }

    private boolean dialogSelected(String id) {
        var config = configs.file("config.yml");
        return !closed && config.getString("gui.menus." + id + ".style", config.getString("gui.style", "INVENTORY"))
                .equalsIgnoreCase("DIALOG") && (renderer.available() || spigot != null);
    }

    private String configured(MessageService messages, String id, String key, String fallback) {
        String value = configs.file("config.yml").getString("gui.menus." + id + "." + key);
        return value == null || value.isBlank() ? fallback : messages.menuLegacy(value, Map.of());
    }

    private void applyInventoryText(MessageService messages, Inventory inventory, String id) {
        var slots = configs.file("config.yml").getConfigurationSection("gui.menus." + id + ".inventory.slots");
        if (slots == null) return;
        for (int slot = 0; slot < inventory.getSize(); slot++) {
            var change = slots.getConfigurationSection(Integer.toString(slot));
            var stack = inventory.getItem(slot);
            if (change == null || stack == null) continue;
            var meta = stack.getItemMeta();
            if (meta == null) continue;
            if (change.isString("label")) meta.setDisplayName(messages.menuLegacy(change.getString("label"), Map.of()));
            if (change.isList("hover")) meta.setLore(change.getStringList("hover").stream()
                    .map(line -> messages.menuLegacy(line, Map.of())).toList());
            stack = stack.clone();
            stack.setItemMeta(meta);
            inventory.setItem(slot, stack);
        }
    }

    private void present(MessageService messages, Player player, Inventory inventory, Screen screen, Collection<Integer> slots,
                         Map<Integer, String> secondary, Collection<Integer> factSlots, ClickHandler handler, Runnable dismissed) {
        Inventory actual = prepareBaseline(player);
        var config = configs.file("config.yml");
        String path = "gui.menus." + screen.id + ".dialog";
        int defaultPage = screen.id.equals("kits-settings") ? 12 : config.getInt("gui.dialog.rows-per-page", 8);
        String title = configured(messages, screen.id, "dialog.title", screen.title);
        var menu = new Menu(screen.id, new WeakReference<>(player), actual, inventory,
                title.isBlank() ? Component.text(SmallCaps.text("EssentialsDX")) : fromLegacy(title),
                entries(messages, inventory, slots, secondary, factSlots, config.getConfigurationSection(path + ".slots")),
                handler, dismissed, configs.revision(), Math.clamp(config.getInt(path + ".rows-per-page", defaultPage), 4, 12),
                Math.clamp(config.getInt(path + ".columns", config.getInt("gui.dialog.columns", 1)), 1, 2));
        show(player, new Session(menu, 0));
    }

    private Inventory prepareBaseline(Player player) {
        dismiss(player, false);
        Inventory actual = player.getOpenInventory().getTopInventory();
        if (actual.getType() == InventoryType.CRAFTING || actual.getType() == InventoryType.CREATIVE) return actual;
        player.closeInventory();
        return player.getOpenInventory().getTopInventory();
    }

    private static List<Entry> entries(MessageService messages, Inventory inventory, Collection<Integer> slots,
                                       Map<Integer, String> secondary, Collection<Integer> factSlots,
                                       org.bukkit.configuration.ConfigurationSection overrides) {
        var result = new ArrayList<Entry>();
        var actions = new TreeSet<>(slots);
        actions.addAll(secondary.keySet());
        for (int slot = 0; slot < inventory.getSize(); slot++) {
            var item = inventory.getItem(slot);
            if (item == null || item.getType().isAir()) continue;
            var meta = item.getItemMeta();
            String rawName = meta != null && meta.hasDisplayName() ? meta.getDisplayName() : materialLabel(item.getType());
            String plainName = ChatColor.stripColor(rawName).strip();
            if (plainName.isBlank() || (slot >= inventory.getSize() - 9 && isClose(plainName))) continue;
            boolean actionable = actions.contains(slot);
            if (!actionable && (factSlots == null ? item.getType().name().endsWith("GLASS_PANE") : !factSlots.contains(slot))) {
                continue;
            }
            var override = overrides == null ? null : overrides.getConfigurationSection(Integer.toString(slot));
            var label = fromLegacy(override != null && override.isString("label")
                    ? messages.menuLegacy(override.getString("label"), Map.of()) : rawName);
            var details = new ArrayList<Component>();
            if (override != null && override.isList("hover")) {
                override.getStringList("hover").stream().limit(MAX_DETAIL_LINES)
                        .map(line -> fromLegacy(messages.menuLegacy(line, Map.of()), MAX_DETAIL_TEXT)).forEach(details::add);
            } else if (meta != null && meta.hasLore() && meta.getLore() != null) {
                for (String line : meta.getLore()) {
                    if (details.size() == MAX_DETAIL_LINES) break;
                    if (readableLore(line)) details.add(fromLegacy(line, MAX_DETAIL_TEXT));
                }
            }
            var sprite = DialogSprite.of(item.getType());
            if (slots.contains(slot)) result.add(new Entry(slot, ClickType.LEFT, label, details, sprite, null));
            if (secondary.containsKey(slot)) {
                result.add(new Entry(slot, ClickType.RIGHT, fromLegacy(override != null && override.isString("secondary-label")
                        ? messages.menuLegacy(override.getString("secondary-label"), Map.of())
                        : secondary.get(slot).startsWith("§") ? secondary.get(slot) : SmallCaps.text(secondary.get(slot))), List.of(), sprite, null));
            }
            if (!actionable) {
                var preview = item.getType() == Material.PLAYER_HEAD
                        ? new DialogRenderer.Preview(item, label) : null;
                result.add(new Entry(slot, null, label, details, sprite, preview));
            }
        }
        return List.copyOf(result);
    }

    private static String materialLabel(Material material) {
        var words = material.name().toLowerCase(Locale.ROOT).split("_");
        for (int index = 0; index < words.length; index++) {
            var word = words[index];
            words[index] = Character.toUpperCase(word.charAt(0)) + word.substring(1);
        }
        return SmallCaps.text(String.join(" ", words));
    }

    static boolean readableLore(String value) {
        String plain = ChatColor.stripColor(value).strip().toLowerCase(Locale.ROOT);
        return !plain.isBlank() && !CLICK_HINT.matcher(plain).find();
    }

    static boolean isClose(String label) {
        return switch (SmallCaps.text(label.replace('ꜱ', 's'))) {
            case "ᴄʟᴏsᴇ", "ᴄʟᴏsᴇ ᴅᴇsᴋ" -> true;
            default -> false;
        };
    }

    private static Component fromLegacy(String value) {
        return fromLegacy(value, MAX_MENU_TEXT);
    }

    static Component dialogText(MessageService messages, String template, Map<String, ?> values) {
        return fromLegacy(messages.menuLegacy(template, values), MAX_DETAIL_TEXT);
    }

    private static Component fromLegacy(String value, int limit) {
        int length = value.codePointCount(0, value.length());
        if (length > limit) value = value.substring(0, value.offsetByCodePoints(0, limit)) + "…";
        return LEGACY.deserialize(value);
    }

    private void show(Player player, Session session) {
        var menu = session.menu;
        var lines = new ArrayList<DialogRenderer.Line>();
        var previews = new ArrayList<DialogRenderer.Preview>();
        var buttons = new ArrayList<DialogRenderer.Button>();
        int start = session.page * menu.pageSize;
        int end = Math.min(menu.entries.size(), start + menu.pageSize);
        for (int index = start; index < end; index++) {
            Entry entry = menu.entries.get(index);
            if (entry.click != null) {
                Component tooltip = entry.details.isEmpty() ? null : Component.join(
                        net.kyori.adventure.text.JoinConfiguration.newlines(), entry.details);
                buttons.add(new DialogRenderer.Button(Integer.toString(index), entry.label, tooltip, entry.sprite));
            } else if (entry.preview != null) {
                previews.add(entry.preview);
            } else {
                Component row = Component.empty().append(entry.label);
                if (!entry.details.isEmpty()) {
                    var divide = entry.details.size() > 1 ? Component.newline() : Component.text("  ·  ");
                    row = row.append(divide).append(Component.join(net.kyori.adventure.text.JoinConfiguration.newlines(), entry.details));
                }
                lines.add(new DialogRenderer.Line(row, entry.sprite));
            }
        }
        if (session.page > 0) buttons.add(new DialogRenderer.Button("previous", Component.text(SmallCaps.text("‹ Previous")), null));
        if (end < menu.entries.size()) buttons.add(new DialogRenderer.Button("next", Component.text(SmallCaps.text("Next ›")), null));
        Component title = menu.title;
        if (menu.entries.size() > menu.pageSize) {
            int pages = (menu.entries.size() + menu.pageSize - 1) / menu.pageSize;
            title = title.append(Component.text("  ·  " + (session.page + 1) + "/" + pages));
        }
        var exit = new DialogRenderer.Button("close", Component.text(SmallCaps.text("Close")), null);
        var dialog = new DialogRenderer.View(title, lines, previews, buttons, null, menu.columns, true, exit);
        if (!display(player, session, dialog)) {
            clearRenderer(player);
            player.openInventory(menu.inventory);
        }
    }

    private boolean showForm(Player player, Session session) {
        var form = session.form;
        var submit = new DialogRenderer.Button("submit", form.submit, null);
        var back = new DialogRenderer.Button("back", Component.text(SmallCaps.text("Back")), null);
        return display(player, session, new DialogRenderer.View(form.title, List.of(), List.of(), List.of(submit),
                form.input, 1, true, back));
    }

    private boolean display(Player player, Session session, DialogRenderer.View dialog) {
        UUID owner = player.getUniqueId();
        sessions.put(owner, session);
        var weakPresentation = new WeakReference<>(this);
        var weakSession = new WeakReference<>(session);
        java.util.function.BiConsumer<String, String> callback = (id, value) -> {
            MenuPresentation presentation = weakPresentation.get();
            Session view = weakSession.get();
            if (presentation != null && view != null) presentation.clicked(owner, view, id, value);
        };
        boolean rendered;
        if (session.grid != null) {
            rendered = spigot == null ? renderer.showGrid(player, dialog, callback) : spigot.showGrid(player, dialog, callback);
        } else {
            rendered = spigot == null ? renderer.show(player, dialog, callback) : spigot.show(player, dialog, callback);
        }
        if (!rendered) sessions.remove(owner, session);
        return rendered;
    }

    private void clicked(UUID owner, Session source, String id, String value) {
        Player player = source.menu.owner.get();
        if (player == null) return;
        scheduler.runEntity(player, () -> {
            if (closed || sessions.get(owner) != source || !player.isOnline()) return;
            var menu = source.menu;
            if (player.getOpenInventory().getTopInventory() != menu.baseline || !dialogSelected(menu.id)
                    || configs.revision() != menu.revision || id.equals("close")) {
                dismiss(player, true);
                return;
            }
            if (source.grid != null) {
                source.grid.accept(id, value);
                return;
            }
            if (source.form != null) {
                if (id.equals("back")) {
                    show(player, new Session(menu, source.page));
                } else if (id.equals("submit") && value != null) {
                    source.form.action.accept(value.strip());
                    rearm(player, owner, source);
                }
                return;
            }
            if (id.equals("previous") || id.equals("next")) {
                int page = source.page + (id.equals("next") ? 1 : -1);
                if (page >= 0 && page * menu.pageSize < menu.entries.size()) show(player, new Session(menu, page));
                return;
            }
            int index;
            try { index = Integer.parseInt(id); }
            catch (NumberFormatException invalid) { return; }
            if (index < source.page * menu.pageSize || index >= Math.min(menu.entries.size(), (source.page + 1) * menu.pageSize)) return;
            Entry entry = menu.entries.get(index);
            if (entry.click == null) return;
            menu.handler.click(entry.slot, entry.click);
            rearm(player, owner, source);
        }, () -> dismissRetired(owner, source));
    }

    private void rearm(Player player, UUID owner, Session source) {
        // Some actions schedule a transition next tick. Refresh only if this still owns focus.
        scheduler.runLaterEntity(player, () -> {
            if (sessions.get(owner) != source) return;
            if (!dialogSelected(source.menu.id) || configs.revision() != source.menu.revision) dismiss(player, true);
            else if (source.form != null) {
                if (!showForm(player, new Session(source.menu, source.page, source.form))) clearRenderer(player);
            } else show(player, new Session(source.menu, source.page));
        }, () -> dismissRetired(owner, source), 2L);
    }

    private void clearRenderer(Player player) {
        if (spigot == null) renderer.close(player); else spigot.close(player);
    }

    private boolean dismiss(Player player, boolean clear) {
        UUID owner = player.getUniqueId();
        Session session = sessions.get(owner);
        if (session == null || session.menu.owner.get() != player || !sessions.remove(owner, session)) return false;
        if (clear) clearRenderer(player);
        session.menu.dismissed.run();
        return true;
    }

    private void dismissRetired(UUID owner, Session session) {
        if (sessions.remove(owner, session)) session.menu.dismissed.run();
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void inventoryOpened(InventoryOpenEvent event) {
        if (event.getPlayer() instanceof Player player) dismiss(player, true);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void playerQuit(PlayerQuitEvent event) {
        dismiss(event.getPlayer(), false);
    }

    @Override public void close() {
        closed = true;
        sessions.clear();
        screens.clear();
        renderer.close();
        if (spigot != null) spigot.close();
    }
}
