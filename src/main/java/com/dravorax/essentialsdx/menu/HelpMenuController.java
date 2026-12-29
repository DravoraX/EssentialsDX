package com.dravorax.essentialsdx.menu;

import com.dravorax.essentialsdx.command.CommandRegistry;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Predicate;
import org.bukkit.Material;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;

/** One read-only renderer for the player guide and the permission-gated command catalog. */
public final class HelpMenuController implements Listener {
    public static final String PLAYER_PERMISSION = "essentialsdx.command.help";
    public static final String ADMIN_PERMISSION = "essentialsdx.admin.help";
    private static final String PLAYER_CONFIG = "modules/player/config.yml";
    private static final String INDEX_ID = "all-commands";
    private static final Map<String, Integer> CONTROLS = Map.of(
            "header", 4, "previous", 45, "back", 48, "close", 49, "next", 53);
    private final ConfigurationManager configurations;
    private final MessageService messages;
    private final PlatformScheduler scheduler;
    private final CommandRegistry registry;
    private final Predicate<String> active;

    public enum View {
        PLAYER("modules/player/player-help-menu.yml", "player-help", PLAYER_PERMISSION,
                "help-gui", "/help", "Player Guide"),
        ADMIN("modules/player/help-menu.yml", "help", ADMIN_PERMISSION,
                "admin-help-gui", "/admin help", "Command Catalog");

        private final String file;
        private final String presentation;
        private final String permission;
        private final String graphicalSetting;
        private final String command;
        private final String title;

        View(String file, String presentation, String permission, String graphicalSetting, String command, String title) {
            this.file = file;
            this.presentation = presentation;
            this.permission = permission;
            this.graphicalSetting = graphicalSetting;
            this.command = command;
            this.title = title;
        }
    }

    public HelpMenuController(ConfigurationManager configurations, MessageService messages,
                              PlatformScheduler scheduler, CommandRegistry registry) {
        this(configurations, messages, scheduler, registry, command -> true);
    }

    public HelpMenuController(ConfigurationManager configurations, MessageService messages,
                              PlatformScheduler scheduler, CommandRegistry registry, Predicate<String> active) {
        this.configurations = configurations;
        this.messages = messages;
        this.scheduler = scheduler;
        this.registry = registry;
        this.active = active;
    }

    public void show(CommandSender sender, View view, String category) {
        if (!allowed(sender, view)) return;
        if (sender instanceof Player player && configurations.file(PLAYER_CONFIG).getBoolean(view.graphicalSetting, true)) {
            open(player, view, category, 0, 0);
            return;
        }
        var config = configurations.file(view.file);
        var topics = topics(sender, view, config);
        var topic = category.isBlank() ? null : findTopic(topics, category);
        if (!category.isBlank() && topic == null) {
            messages.send(sender, "player.help-category-missing", Map.of("category", category));
            return;
        }

        sendText(sender, view, config, topics, topic);
    }

    public List<String> categories(CommandSender sender, View view) {
        if (!sender.hasPermission(view.permission)) return List.of();
        return topics(sender, view, configurations.file(view.file)).stream()
                .map(HelpGuide.Topic::id).sorted(String.CASE_INSENSITIVE_ORDER).toList();
    }

    private List<HelpGuide.Topic> topics(CommandSender sender, View view, ConfigurationSection config) {
        var topics = HelpGuide.topics(config, sender, label -> accessible(sender, label));
        if (view != View.ADMIN || !config.getBoolean("include-command-index", true)) return topics;
        var indexEntries = registry.helpEntries().stream()
                .filter(command -> accessible(sender, command.label()))
                .map(command -> new HelpGuide.Entry("/" + command.label(), "PAPER", command.usage(),
                        List.of(command.description()))).toList();
        if (indexEntries.isEmpty()) return topics;
        var indexed = new ArrayList<HelpGuide.Topic>(topics.size() + 1);
        indexed.addAll(topics.stream().filter(topic -> !topic.id().equals(INDEX_ID)).toList());
        indexed.add(new HelpGuide.Topic(INDEX_ID, "<aqua>All Commands</aqua>", "BOOK", -1,
                List.of("<muted>Find the syntax and purpose of every EssentialsDX command you can use.</muted>"),
                indexEntries));
        return List.copyOf(indexed);
    }

    private boolean accessible(CommandSender sender, String label) {
        return registry.access(label).filter(access -> access.moduleEnabled() && access.commandEnabled()
                && sender.hasPermission(access.permission()) && active.test(access.command())).isPresent();
    }

    private static HelpGuide.Topic findTopic(List<HelpGuide.Topic> topics, String category) {
        return topics.stream().filter(topic -> topic.id().equals(category.toLowerCase(Locale.ROOT)))
                .findFirst().orElse(null);
    }

    private void sendText(CommandSender sender, View view, ConfigurationSection config, List<HelpGuide.Topic> topics,
                          HelpGuide.Topic selected) {
        Map<String, String> values = Map.of("server", server());
        messages.sendRaw(sender, config.getString("title", view.title), values);
        if (topics.isEmpty()) {
            messages.send(sender, "player.help-no-topics");
        } else if (selected == null) {
            messages.send(sender, "player.help-text-topics", Map.of("command", view.command));
            for (var topic : topics) {
                messages.sendRaw(sender, "<aqua><command></aqua> <muted>·</muted> " + topic.title(),
                        Map.of("command", view.command + " " + topic.id(), "server", server()));
            }
        } else {
            messages.sendRaw(sender, selected.title(), values);
            for (var entry : selected.entries()) {
                var entryValues = values(entry);
                messages.sendRaw(sender, entry.title(), entryValues);
                entry.lines().forEach(line -> messages.sendRaw(sender, line, entryValues));
            }
        }
    }

    private void open(Player player, View view, String category, int page, int homePage) {
        if (!allowed(player, view)) return;
        var config = configurations.file(view.file);
        var topics = topics(player, view, config);
        var topic = category.isBlank() ? null : findTopic(topics, category);
        if (!category.isBlank() && topic == null) {
            messages.send(player, "player.help-category-missing", Map.of("category", category));
            return;
        }

        int size = Math.clamp(config.getInt("size", 54), 27, 54);
        size -= size % 9;
        var controls = MenuSlots.controls(config, size, CONTROLS);
        var content = MenuSlots.content(config.getIntegerList("content-slots"), size, Set.copyOf(controls.values()));
        int capacity = topic == null ? size - controls.size() : content.size();
        int itemCount = topic == null ? topics.size() : topic.entries().size();
        int lastPage = Math.max(0, (itemCount - 1) / capacity);
        int currentPage = Math.clamp(page, 0, lastPage);
        var title = topic == null ? config.getString("title", view.title)
                : config.getString("category-title", "Help · <category>");
        var variables = Map.of("category", topic == null ? "" : plain(topic.title()), "server", server());
        var session = new HelpSession(player.getUniqueId(), view, configurations.revision());
        session.inventory = MenuPresentation.create(messages, session, size,
                messages.menuLegacy(title, variables), view.presentation);

        if (config.getBoolean("fill-unused-slots", false)) {
            var filler = configuredItem(config, "filler", Material.BLACK_STAINED_GLASS_PANE, " ", Map.of());
            for (int slot = 0; slot < size; slot++) session.inventory.setItem(slot, filler);
        }

        int start = currentPage * capacity;
        int end = Math.min(itemCount, start + capacity);
        if (topic == null) {
            var occupied = new HashSet<>(controls.values());
            for (int index = start; index < end; index++) {
                var item = topics.get(index);
                int position = index - start;
                int preferred = item.slot() >= 0 ? item.slot() : content.get(position % content.size());
                int slot = MenuSlots.claim(preferred, size, occupied);
                session.inventory.setItem(slot, item(item.material(), Material.BOOK, item.title(), item.lore(), variables));
                session.actions.put(slot, owner -> open(owner, view, item.id(), 0, currentPage));
            }
        } else {
            for (int index = start; index < end; index++) {
                var entry = topic.entries().get(index);
                int slot = content.get(index - start);
                session.inventory.setItem(slot, item(entry.material(), Material.PAPER, entry.title(),
                        entry.lines(), values(entry)));
                session.facts.add(slot);
            }
            button(session, config, controls, "back", Material.ARROW, "<aqua>Back to Topics</aqua>",
                    owner -> open(owner, view, "", homePage, homePage));
        }
        if (itemCount == 0) {
            int slot = MenuSlots.claim(config.getInt("empty-slot", 22), size, new HashSet<>(controls.values()));
            session.inventory.setItem(slot, configuredItem(config, "empty", Material.PAPER, "No topics available", Map.of()));
            session.facts.add(slot);
        }

        Map<String, ?> headerValues = Map.of("server", server(), "instruction", topic == null
                ? "Choose a topic" : plain(topic.title()), "page", currentPage + 1, "pages", lastPage + 1);
        session.inventory.setItem(controls.get("header"), configuredItem(config, "header", Material.BOOK,
                "<aqua><instruction></aqua>", headerValues));
        session.facts.add(controls.get("header"));
        button(session, config, controls, "close", Material.BARRIER, "<muted>Close</muted>", owner -> { });
        if (currentPage > 0) button(session, config, controls, "previous", Material.ARROW, "<aqua>Previous Page</aqua>",
                owner -> open(owner, view, category, currentPage - 1, homePage));
        if (currentPage < lastPage) button(session, config, controls, "next", Material.ARROW, "<aqua>Next Page</aqua>",
                owner -> open(owner, view, category, currentPage + 1, homePage));

        MenuPresentation.open(messages, player, session.inventory, session.actions.keySet(), Map.of(),
                session.facts, (slot, click) -> select(player, session, slot));
        messages.sound(player, "menu-open", 0.42f, 1.3f);
    }

    private boolean allowed(CommandSender sender, View view) {
        if (!sender.hasPermission(view.permission)) {
            messages.send(sender, "error.no-permission");
            return false;
        }
        if (view == View.ADMIN) return true;
        var config = configurations.file(PLAYER_CONFIG);
        if (config.getBoolean("enabled", true) && config.getBoolean("commands.help", true)) return true;
        messages.send(sender, "error.module-disabled", Map.of("module", "player"));
        return false;
    }

    private void button(HelpSession session, ConfigurationSection config, Map<String, Integer> controls,
                        String key, Material fallback, String name, Consumer<Player> action) {
        int slot = controls.get(key);
        session.inventory.setItem(slot, configuredItem(config, key, fallback, name, Map.of()));
        session.actions.put(slot, action);
    }

    private ItemStack configuredItem(ConfigurationSection config, String key, Material fallback, String name,
                                     Map<String, ?> values) {
        return item(config.getString(key + "-material", fallback.name()), fallback,
                config.getString(key + "-name", name), config.getStringList(key + "-lore"), values);
    }

    private ItemStack item(String materialName, Material fallback, String name, List<String> lore, Map<String, ?> values) {
        var material = Material.matchMaterial(materialName);
        var stack = new ItemStack(material == null || material.isAir() || !material.isItem() ? fallback : material);
        var meta = stack.getItemMeta();
        meta.setDisplayName(messages.menuLegacy(name, values));
        if (!lore.isEmpty()) meta.setLore(lore.stream().map(line -> messages.menuLegacy(line, values)).toList());
        stack.setItemMeta(meta);
        return stack;
    }

    private Map<String, String> values(HelpGuide.Entry entry) {
        return Map.of("server", server(), "command", entry.command());
    }

    private String server() {
        return configurations.file("config.yml").getString("branding.server-name", "Your Network");
    }

    private static String plain(String text) {
        return text.replaceAll("<[^>]+>", "");
    }

    @EventHandler(ignoreCancelled = true)
    public void onClick(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof HelpSession session)) return;
        event.setCancelled(true);
        if (event.getWhoClicked() instanceof Player player) select(player, session, event.getRawSlot());
    }

    private void select(Player player, HelpSession session, int slot) {
        if (!session.owner.equals(player.getUniqueId())) return;
        var action = session.actions.get(slot);
        if (action == null) return;
        MenuTransitions.nextTick(messages, scheduler, player, session.inventory, () -> {
            MenuPresentation.close(messages, player);
            if (configurations.revision() == session.revision && allowed(player, session.view)) action.accept(player);
        });
    }

    @EventHandler(ignoreCancelled = true)
    public void onDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof HelpSession) event.setCancelled(true);
    }

    private static final class HelpSession implements InventoryHolder {
        private final UUID owner;
        private final View view;
        private final long revision;
        private final Map<Integer, Consumer<Player>> actions = new LinkedHashMap<>();
        private final List<Integer> facts = new ArrayList<>();
        private Inventory inventory;

        private HelpSession(UUID owner, View view, long revision) {
            this.owner = owner;
            this.view = view;
            this.revision = revision;
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }
}
