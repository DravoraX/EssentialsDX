package com.dravorax.essentialsdx.menu;

import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

/** Config-driven, read-only command guide with one scannable category per task. */
public final class HelpMenuController implements Listener {
    private static final String FILE = "modules/player/help-menu.yml";
    private static final Map<String, Integer> CONTROLS = Map.of("header", 4, "back", 48, "close", 49);
    private final ConfigurationManager configurations;
    private final MessageService messages;
    private final com.dravorax.essentialsdx.platform.PlatformScheduler scheduler;
    private final java.util.function.Predicate<String> registered;
    private static final java.util.regex.Pattern HELP_COMMAND = java.util.regex.Pattern.compile("(?<!<)/([a-z][a-z0-9_-]*)", java.util.regex.Pattern.CASE_INSENSITIVE);

    public HelpMenuController(final ConfigurationManager configurations, final MessageService messages,
                               final com.dravorax.essentialsdx.platform.PlatformScheduler scheduler) {
        this(configurations, messages, scheduler, null);
    }

    public HelpMenuController(final ConfigurationManager configurations, final MessageService messages,
                              final com.dravorax.essentialsdx.platform.PlatformScheduler scheduler,
                              final java.util.function.Predicate<String> registered) {
        this.configurations = configurations;
        this.messages = messages;
        this.scheduler = scheduler;
        this.registered = registered;
    }

    public void open(final Player player) {
        if (!enabled(player)) return;
        if (!player.hasPermission("essentialsdx.command.help")) {
            messages.send(player, "error.no-permission");
            return;
        }
        final int size = size();
        final HelpSession session = session(configurations.file(FILE).getString("title", "EssentialsDX Hᴇʟᴘ"),
                Map.of("server", server()), size);
        final ConfigurationSection categories = configurations.file(FILE).getConfigurationSection("categories");
        int visible = 0;
        final java.util.Set<Integer> occupied = new java.util.HashSet<>(controls(size).values());
        if (categories != null) {
            for (final String id : categories.getKeys(false)) {
                final String root = id + '.';
                if (!categories.getBoolean(root + "enabled", true)
                        || !allowed(player, categories.getString(root + "permission", "")) || !hasVisibleEntry(player, categories.getConfigurationSection(id))) {
                    continue;
                }
                final int slot = MenuSlots.claim(categories.getInt(root + "slot", 10 + visible * 2), size, occupied);
                session.inventory.setItem(slot, item(
                        material(categories.getString(root + "material", "BOOK"), Material.BOOK),
                        categories.getString(root + "name", readable(id)),
                        categories.getStringList(root + "lore"), Map.of("server", server())));
                session.action(slot, clicker -> openCategory(clicker, id));
                visible++;
            }
        }
        addHeader(session.inventory, "Choose what you want to do");
        addClose(session);
        show(player, session);
    }

    public boolean openCategory(final Player player, final String id) {
        if (!enabled(player)) return false;
        if (!player.hasPermission("essentialsdx.command.help")) {
            messages.send(player, "error.no-permission");
            return false;
        }
        final ConfigurationSection category = configurations.file(FILE)
                .getConfigurationSection("categories." + id.toLowerCase(Locale.ROOT));
        if (category == null || !category.getBoolean("enabled", true)
                || !allowed(player, category.getString("permission", "")) || !hasVisibleEntry(player, category)) {
            messages.send(player, "player.help-category-missing", Map.of("category", id));
            return false;
        }
        final int size = size();
        final Map<String, Object> titleValues = Map.of(
                "category", plain(category.getString("name", readable(id))), "server", server());
        final HelpSession session = session(configurations.file(FILE).getString(
                "category-title", "Hᴇʟᴘ · <category>"), titleValues, size);
        addHeader(session.inventory, plain(category.getString("name", readable(id))));
        final List<Integer> slots = contentSlots(size);
        final ConfigurationSection entries = category.getConfigurationSection("entries");
        int position = 0;
        if (entries != null) {
            for (final String entry : entries.getKeys(false)) {
                if (position >= slots.size()) {
                    break;
                }
                final String root = entry + '.';
                if (!entries.getBoolean(root + "enabled", true)
                        || !allowed(player, entries.getString(root + "permission", "")) || !hasRegisteredCommand(entries.getStringList(root + "lore"))) {
                    continue;
                }
                session.inventory.setItem(slots.get(position++), item(
                        material(entries.getString(root + "material", "PAPER"), Material.PAPER),
                        entries.getString(root + "name", readable(entry)),
                        entries.getStringList(root + "lore").stream().filter(this::showsOnlyRegisteredCommands).toList(), Map.of("server", server())));
            }
        }
        if (position == 0) {
            session.inventory.setItem(bounded(configurations.file(FILE).getInt("empty-slot", 22), size),
                    configuredItem("empty", Material.BARRIER, Map.of()));
        }
        final int back = configuredSlot("back", 48, size);
        session.inventory.setItem(back, configuredItem("back", Material.ORANGE_DYE, Map.of()));
        session.action(back, this::open);
        addClose(session);
        show(player, session);
        return true;
    }

    public List<String> categories(final Player player) {
        final ConfigurationSection categories = configurations.file(FILE).getConfigurationSection("categories");
        if (categories == null) {
            return List.of();
        }
        return categories.getKeys(false).stream()
                .filter(id -> categories.getBoolean(id + ".enabled", true))
                .filter(id -> allowed(player, categories.getString(id + ".permission", "")))
                .filter(id -> hasVisibleEntry(player, categories.getConfigurationSection(id)))
                .sorted(String.CASE_INSENSITIVE_ORDER).toList();
    }

    private boolean hasVisibleEntry(Player player, ConfigurationSection category) {
        if (registered == null) return true;
        if (category == null) return false;
        var entries = category.getConfigurationSection("entries");
        return entries == null || entries.getKeys(false).isEmpty() || entries.getKeys(false).stream().anyMatch(id ->
                entries.getBoolean(id + ".enabled", true)
                        && allowed(player, entries.getString(id + ".permission", ""))
                        && hasRegisteredCommand(entries.getStringList(id + ".lore")));
    }

    private boolean hasRegisteredCommand(List<String> lore) {
        if (registered == null) return true;
        var commands = lore.stream().flatMap(line -> HELP_COMMAND.matcher(line).results()).toList();
        return commands.isEmpty() || commands.stream().anyMatch(command -> registered.test(command.group(1)));
    }

    public boolean showsOnlyRegisteredCommands(String line) {
        return registered == null || HELP_COMMAND.matcher(line).results().allMatch(command -> registered.test(command.group(1)));
    }

    private void addHeader(final Inventory inventory, final String instruction) {
        inventory.setItem(configuredSlot("header", 4, inventory.getSize()),
                configuredItem("header", Material.NETHER_STAR,
                        Map.of("server", server(), "instruction", instruction)));
    }

    private HelpSession session(final String title, final Map<String, ?> values, final int size) {
        final HelpSession session = new HelpSession();
        session.inventory = MenuPresentation.create(messages, session, size, messages.menuLegacy(title, values), "help");
        final ItemStack filler = configuredItem("filler", Material.BLACK_STAINED_GLASS_PANE, Map.of());
        for (int slot = 0; configurations.file(FILE).getBoolean("fill-unused-slots", false) && slot < size; slot++) {
            session.inventory.setItem(slot, filler);
        }
        return session;
    }

    private void addClose(final HelpSession session) {
        final int close = configuredSlot("close", 49, session.inventory.getSize());
        session.inventory.setItem(close, configuredItem("close", Material.BARRIER, Map.of()));
        session.action(close, clicker -> { });
    }

    private void show(final Player player, final HelpSession session) {
        MenuPresentation.open(messages, player, session.inventory, session.actions.keySet(),
                (slot, click) -> select(player, session, slot));
        messages.sound(player, "menu-open", 0.42f, 1.3f);
    }

    private List<Integer> contentSlots(final int size) {
        return MenuSlots.content(configurations.file(FILE).getIntegerList("content-slots"), size,
                java.util.Set.copyOf(controls(size).values()));
    }

    private ItemStack configuredItem(final String key, final Material fallback, final Map<String, ?> values) {
        return item(material(configurations.file(FILE).getString(key + "-material", fallback.name()), fallback),
                configurations.file(FILE).getString(key + "-name", key),
                configurations.file(FILE).getStringList(key + "-lore"), values);
    }

    private ItemStack item(final Material material, final String name, final List<String> lore,
                           final Map<String, ?> values) {
        final ItemStack stack = new ItemStack(material);
        final ItemMeta meta = stack.getItemMeta();
        meta.setDisplayName(messages.menuLegacy(name, values));
        if (!lore.isEmpty()) {
            meta.setLore(lore.stream().map(line -> messages.menuLegacy(line, values)).toList());
        }
        stack.setItemMeta(meta);
        return stack;
    }

    private int size() {
        final int configured = configurations.file(FILE).getInt("size", 54);
        final int clamped = Math.max(27, Math.min(54, configured));
        return clamped - clamped % 9;
    }

    private int configuredSlot(final String key, final int fallback, final int size) {
        return controls(size).getOrDefault(key, bounded(fallback, size));
    }

    private Map<String, Integer> controls(final int size) {
        return MenuSlots.controls(configurations.file(FILE), size, CONTROLS);
    }

    private String server() {
        return configurations.file("config.yml").getString("branding.server-name", "Your Network");
    }

    private boolean enabled(final Player player) {
        final var config = configurations.file("modules/player/config.yml");
        if (config.getBoolean("enabled", true) && config.getBoolean("commands.help", true)) return true;
        messages.send(player, "error.module-disabled", Map.of("module", "player"));
        return false;
    }

    private static boolean allowed(final Player player, final String permission) {
        return permission == null || permission.isBlank() || player.hasPermission(permission);
    }

    private static Material material(final String configured, final Material fallback) {
        final Material selected = Material.matchMaterial(configured == null ? "" : configured);
        return selected == null || !selected.isItem() ? fallback : selected;
    }

    private static int bounded(final int slot, final int size) {
        return Math.max(0, Math.min(size - 1, slot));
    }

    private static String readable(final String value) {
        final String normalized = value.toLowerCase(Locale.ROOT).replace('-', ' ').replace('_', ' ');
        return normalized.isBlank() ? value : Character.toUpperCase(normalized.charAt(0)) + normalized.substring(1);
    }

    private static String plain(final String miniMessage) {
        return miniMessage == null ? "Help" : miniMessage.replaceAll("<[^>]+>", "");
    }

    @EventHandler(ignoreCancelled = true)
    public void onClick(final InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof HelpSession session)) {
            return;
        }
        event.setCancelled(true);
        if (event.getWhoClicked() instanceof Player player) select(player, session, event.getRawSlot());
    }

    private void select(Player player, HelpSession session, int slot) {
        if (slot < 0 || slot >= session.inventory.getSize()) return;
        final Consumer<Player> action = session.actions.get(slot);
        if (action != null) {
            MenuTransitions.nextTick(messages, scheduler, player, session.inventory, () -> {
                MenuPresentation.close(messages, player);
                if (player.hasPermission("essentialsdx.command.help")) {
                    action.accept(player);
                } else {
                    messages.send(player, "error.no-permission");
                }
            });
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onDrag(final InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof HelpSession) {
            event.setCancelled(true);
        }
    }

    private static final class HelpSession implements InventoryHolder {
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
