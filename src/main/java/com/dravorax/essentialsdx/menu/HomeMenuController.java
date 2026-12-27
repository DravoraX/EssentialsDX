package com.dravorax.essentialsdx.menu;

import com.dravorax.essentialsdx.api.model.StoredLocation;
import com.dravorax.essentialsdx.api.service.TeleportService;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.home.DefaultHomeService;
import com.dravorax.essentialsdx.home.HomeIcons;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import com.dravorax.essentialsdx.region.RegionProviderRegistry;
import com.dravorax.essentialsdx.storage.LocationRepository;
import com.dravorax.essentialsdx.util.NamePolicy;
import java.util.*;
import java.util.function.Consumer;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;

/** Owner-only dashboard. Every mutation is reviewed, reauthorized and compared with its original state. */
public final class HomeMenuController implements Listener {
    public static final String FILE = "modules/homes/menu.yml";
    private static final String CONFIG = "modules/homes/config.yml";
    private final ConfigurationManager configs;
    private final DefaultHomeService homes;
    private final LocationRepository repository;
    private final RegionProviderRegistry regions;
    private final TeleportService teleports;
    private final PlatformScheduler scheduler;
    private final MessageService messages;

    public HomeMenuController(ConfigurationManager configs, DefaultHomeService homes, LocationRepository repository,
                              RegionProviderRegistry regions, TeleportService teleports, PlatformScheduler scheduler,
                              MessageService messages) {
        this.configs = configs; this.homes = homes; this.repository = repository; this.regions = regions;
        this.teleports = teleports; this.scheduler = scheduler; this.messages = messages;
    }

    public void open(Player player) { open(player, 0); }

    private boolean allowed(Player player, String command) {
        return player.isOnline() && configs.file(CONFIG).getBoolean("enabled", true)
                && configs.file(CONFIG).getBoolean("commands." + command, true)
                && player.hasPermission("essentialsdx.command." + command);
    }

    private boolean browserAllowed(Player player) {
        return player.isOnline() && player.hasPermission("essentialsdx.command.home")
                && configs.file(CONFIG).getBoolean("enabled", true)
                && (configs.file(CONFIG).getBoolean("commands.home", true) || configs.file(CONFIG).getBoolean("commands.homes", true));
    }

    private void open(Player player, int requestedPage) {
        open(player, requestedPage, false);
    }

    private void open(Player player, int requestedPage, boolean editing) {
        if (!browserAllowed(player)) { messages.send(player, "error.no-permission"); return; }
        var entries = new ArrayList<>(repository.homeEntries(player.getUniqueId()).entrySet());
        var menuConfig = configs.file(FILE);
        int limit = homes.limit(player);
        int count = editing ? entries.size() : HomeMenuLayout.visibleCount(entries.size(), limit,
                Math.clamp(Math.max(menuConfig.getInt("unlimited-visible-slots", 5),
                        configs.file("config.yml").getInt("homes.default-limit", 5)), 1, 100));
        int size = Math.max(36, Math.min(54, configs.file(FILE).getInt("size", 36)));
        size -= size % 9;
        var controls = MenuSlots.controls(configs.file(FILE), size, Map.of("previous", 45, "close", 49, "next", 53, "info", 4));
        var pairs = HomeMenuLayout.pairs(configs.file(FILE).getIntegerList("home-slots"), size,
                Math.min(7, Math.max(1, count)), new HashSet<>(controls.values()));
        if (pairs.isEmpty()) { tell(player, "layout-error", "<red>No usable home slots. Ask an owner to check home-slots.</red>", Map.of()); return; }
        int pages = Math.max(1, (count + pairs.size() - 1) / pairs.size());
        int page = Math.max(0, Math.min(requestedPage, pages - 1));
        var values = Map.<String, Object>of("count", entries.size(), "limit", limit == Integer.MAX_VALUE ? "∞" : limit,
                "page", page + 1, "pages", pages);
        boolean dialog = MenuPresentation.usesDialog(messages, "homes-browser");
        Session menu = session(player, size, editing ? "edit-homes-title" : "title",
                editing ? "<body>Eᴅɪᴛ Hᴏᴍᴇs</body>" : "<body>Hᴏᴍᴇs</body>", values, "homes-browser");
        if (editing) {
            button(menu, controls.get("info"), "edit-homes-back", Material.ARROW, "<body>Bᴀᴄᴋ ᴛᴏ Hᴏᴍᴇs</body>", this::open);
        } else if (!entries.isEmpty() && dialog) {
            button(menu, controls.get("info"), "edit-homes", Material.NAME_TAG, "<body>Eᴅɪᴛ Hᴏᴍᴇs</body>", p -> open(p, 0, true));
        } else {
            icon(menu, controls.get("info"), "info", Material.WHITE_BANNER, "<body>Yᴏᴜʀ Hᴏᴍᴇs</body>",
                    List.of("<muted>Saved <body><count></body> / <body><limit></body></muted>", "<muted>Page <page>/<pages></muted>"), values);
        }
        Set<String> usedNames = new HashSet<>();
        entries.forEach(entry -> usedNames.add(entry.getKey()));
        var emptyNames = new ArrayList<String>();
        for (int n = 1; emptyNames.size() < Math.min(100, Math.max(0, count - entries.size())); n++) {
            String name = "home" + n;
            if (usedNames.add(name)) emptyNames.add(name);
        }
        for (int offset = 0; offset < pairs.size(); offset++) {
            int index = page * pairs.size() + offset;
            if (index >= count) break;
            var pair = pairs.get(offset);
            boolean saved = index < entries.size();
            String name = saved ? entries.get(index).getKey() : emptyNames.get(index - entries.size());
            var home = saved ? entries.get(index).getValue() : null;
            var card = new HashMap<String, Object>(); card.put("destination", name); card.put("slot", index + 1);
            if (saved) {
                StoredLocation destination = home.location();
                card.putAll(locationValues(destination));
                String key = editing ? "edit-entry" : dialog ? "dialog-entry" : "entry";
                menu.inventory.setItem(pair.home(), MenuItems.configured(menuConfig, key, "entry", Material.CYAN_BED,
                        menuConfig.getString("entry-name", "<body><destination></body>"),
                        editing ? List.of("<muted>Rename, change the icon or remove this home.</muted>")
                                : dialog ? List.of("<action>Travel to this home</action>", "<muted>Use Edit Homes to make changes.</muted>")
                                : List.of("<action>Left click to travel</action>", "<muted>Right click to edit</muted>"),
                        messages, card, HomeIcons.displayed(menuConfig, home.icon())));
                menu.actions.put(pair.home(), p -> { if (editing || menu.right) manage(p, name, home); else travel(p, name, destination); });
                if (editing) continue;
                menu.dialogHiddenSlots.add(pair.manage());
                icon(menu, pair.manage(), "remove", Material.RED_DYE, "<red>Rᴇᴍᴏᴠᴇ <destination></red>",
                        List.of("<muted>A confirmation opens first.</muted>", "<muted>Right click for home options.</muted>"), card);
                menu.actions.put(pair.manage(), p -> { if (menu.right) manage(p, name, home); else deleteReview(p, name, destination); });
            } else {
                icon(menu, pair.home(), "empty", Material.GRAY_BED, "<muted>Hᴏᴍᴇ <slot></muted>",
                        List.of("<muted>Not set yet.</muted>", "<muted>Use the dye below to save a location.</muted>"), card);
                icon(menu, pair.manage(), "create", Material.LIME_DYE, "<green>Sᴇᴛ Hᴏᴍᴇ <slot></green>",
                        List.of("<muted>Save your current location.</muted>", "<muted>Review before saving as <destination>.</muted>"), card);
                menu.actions.put(pair.manage(), p -> createReview(p, name));
            }
        }
        menu.dialogFacts = count == 0 ? List.of(13) : List.of();
        if (count == 0) icon(menu, 13, "no-slots", Material.GRAY_BED, "<body>Nᴏ Hᴏᴍᴇ Sʟᴏᴛs</body>",
                List.of("<muted>Ask an owner about your home allowance.</muted>"), Map.of());
        if (page > 0) button(menu, controls.get("previous"), "previous", Material.ARROW, "<body>← Pʀᴇᴠɪᴏᴜs</body>", p -> open(p, page - 1, editing));
        button(menu, controls.get("close"), "close", Material.BARRIER, "<red>Cʟᴏsᴇ</red>", p -> MenuPresentation.close(messages, p));
        if (page + 1 < pages) button(menu, controls.get("next"), "next", Material.ARROW, "<body>Nᴇxᴛ →</body>", p -> open(p, page + 1, editing));
        show(player, menu);
    }

    private void travel(Player player, String name, StoredLocation expected) {
        if (!allowed(player, "home")) { messages.send(player, "error.no-permission"); return; }
        if (!homes.find(player.getUniqueId(), name).filter(expected::equals).isPresent()) { changed(player); return; }
        MenuPresentation.close(messages, player);
        teleports.request(player, expected, "home", () -> allowed(player, "home")
                && homes.find(player.getUniqueId(), name).filter(expected::equals).isPresent());
    }

    private void createReview(Player player, String name) {
        if (!allowed(player, "sethome")) { messages.send(player, "error.no-permission"); return; }
        StoredLocation destination = StoredLocation.from(player.getLocation(), regions.active().currentRegion(player), null);
        var values = new HashMap<String, Object>(locationValues(destination)); values.put("destination", name);
        review(player, "set", values, p -> {
            if (!allowed(p, "sethome")) { messages.send(p, "error.no-permission"); return; }
            if (Bukkit.getWorld(destination.world()) == null || configs.file(CONFIG).getStringList("disabled-worlds").stream()
                    .anyMatch(world -> world.equalsIgnoreCase(destination.world()))) { changed(p); return; }
            finishSave(p, repository.setHomeDurably(p.getUniqueId(), name, destination, homes.limit(p), true),
                    LocationRepository.HomeChange.CREATED, () -> messages.send(p, "homes.set", Map.of("home", name)));
        });
    }

    private void deleteReview(Player player, String name, StoredLocation destination) {
        if (!allowed(player, "delhome")) { messages.send(player, "error.no-permission"); return; }
        review(player, "delete", Map.of("destination", name), p -> {
            if (!allowed(p, "delhome")) { messages.send(p, "error.no-permission"); return; }
            finishSave(p, repository.removeHomeDurably(p.getUniqueId(), name, destination),
                    LocationRepository.HomeChange.REMOVED, () -> messages.send(p, "homes.deleted", Map.of("home", name)));
        });
    }

    public void renameReview(Player player, String name, String replacement) {
        if (!allowed(player, "renamehome")) { messages.send(player, "error.no-permission"); return; }
        if (!NamePolicy.validDestinationName(replacement)) { messages.send(player, "homes.invalid-name"); return; }
        var expected = homes.find(player.getUniqueId(), name);
        if (expected.isEmpty() || homes.find(player.getUniqueId(), replacement).isPresent()) {
            tell(player, "rename-conflict", "<red>Home missing or new name already in use. Nothing changed.</red>", Map.of()); return;
        }
        review(player, "rename", Map.of("destination", name, "replacement", replacement), p -> {
            if (!allowed(p, "renamehome")) { messages.send(p, "error.no-permission"); return; }
            finishSave(p, repository.renameHomeDurably(p.getUniqueId(), name, replacement, expected.get()),
                    LocationRepository.HomeChange.RENAMED, () -> tell(p, "renamed",
                            "<green>Home renamed to <body><replacement></body>.</green>", Map.of("replacement", replacement)));
        });
    }

    public void edit(Player player, String name) {
        if (!browserAllowed(player)) { messages.send(player, "error.no-permission"); return; }
        if (!NamePolicy.validDestinationName(name)) { messages.send(player, "homes.invalid-name"); return; }
        repository.homeEntry(player.getUniqueId(), name).ifPresentOrElse(
                home -> manage(player, name.toLowerCase(Locale.ROOT), home),
                () -> messages.send(player, "homes.missing", Map.of("home", name)));
    }

    public void searchIcons(Player player, String name, String query) {
        if (!browserAllowed(player) || !HomeIcons.canChange(configs.file(FILE), player)) {
            messages.send(player, "error.no-permission"); return;
        }
        if (!NamePolicy.validDestinationName(name)) { messages.send(player, "homes.invalid-name"); return; }
        repository.homeEntry(player.getUniqueId(), name).ifPresentOrElse(
                home -> iconPicker(player, name.toLowerCase(Locale.ROOT), home, query),
                () -> messages.send(player, "homes.missing", Map.of("home", name)));
    }

    private void manage(Player player, String name, LocationRepository.HomeEntry home) {
        if (repository.homeEntry(player.getUniqueId(), name).orElse(null) != home) { changed(player); return; }
        var config = configs.file(FILE);
        var values = Map.of("destination", name);
        Session menu = session(player, 27, "manage-title", "<title>Hᴏᴍᴇ Oᴘᴛɪᴏɴs · <destination></title>", values);
        if (allowed(player, "home")) {
            menu.inventory.setItem(4, MenuItems.configured(config, "travel", Material.CYAN_BED,
                    "<action>Tʀᴀᴠᴇʟ</action>", List.of(), messages, values, HomeIcons.displayed(config, home.icon())));
            menu.actions.put(4, p -> travel(p, name, home.location()));
        }
        if (allowed(player, "renamehome")) {
            button(menu, 11, "rename", Material.NAME_TAG, "<body>Rᴇɴᴀᴍᴇ</body>", p -> {
                if (!allowed(p, "renamehome")) { messages.send(p, "error.no-permission"); return; }
                if (MenuPresentation.prompt(messages, p,
                        messages.menuLegacy(config.getString("rename-dialog-title", "<title>Rᴇɴᴀᴍᴇ · <destination></title>"), values),
                        config.getString("rename-dialog-field", "New home name"),
                        config.getString("rename-dialog-submit", "Review name"), 32, replacement -> {
                            if (repository.homeEntry(p.getUniqueId(), name).orElse(null) != home) changed(p);
                            else renameReview(p, name, replacement);
                        })) return;
                MenuPresentation.close(messages, p);
                tell(p, "rename-hint", "<click:suggest_command:'/renamehome <destination> '><body>Click to type the new name.</body></click>", values);
            });
        }
        if (HomeIcons.canChange(config, player)) {
            button(menu, 13, "change-icon", Material.ITEM_FRAME, "<aqua>Cʜᴀɴɢᴇ Iᴄᴏɴ</aqua>",
                    p -> iconPicker(p, name, home, ""));
        }
        if (allowed(player, "delhome")) {
            icon(menu, 15, "remove", Material.RED_DYE, "<red>Rᴇᴍᴏᴠᴇ</red>", List.of(), values);
            menu.actions.put(15, p -> deleteReview(p, name, home.location()));
        }
        button(menu, 22, "back", Material.ARROW, "<body>← Bᴀᴄᴋ</body>", this::open);
        show(player, menu);
    }

    private void iconPicker(Player player, String name, LocationRepository.HomeEntry expected, String query) {
        iconPicker(player, name, expected, query, 0);
    }

    private void iconPicker(Player player, String name, LocationRepository.HomeEntry expected, String query, int page) {
        var config = configs.file(FILE);
        if (!browserAllowed(player) || !HomeIcons.canChange(config, player)) { messages.send(player, "error.no-permission"); return; }
        if (repository.homeEntry(player.getUniqueId(), name).orElse(null) != expected) { changed(player); return; }
        if (MenuPresentation.usesDialog(messages, "homes-icon-picker")) {
            Session grid = session(player, 27, "icon-grid-title", "<title>Choose a Home Icon · <destination></title>",
                    Map.of("destination", name), "homes-icon-picker");
            if (HomeIconGrid.open(messages, player, grid.inventory, config, query,
                    search -> iconGridAction(player, grid, name, expected, () -> iconPicker(player, name, expected, search)),
                    choice -> iconGridAction(player, grid, name, expected, () -> saveIcon(player, name, expected, choice)),
                    () -> iconGridAction(player, grid, name, expected, () -> manage(player, name, expected)))) {
                messages.sound(player, "menu-open", 0.35f, 1.1f);
                return;
            }
        }
        int desired = config.getInt("home-icons.inventory-page-size", 28);
        var results = HomeIcons.search(config, query, page, desired);
        Session menu = session(player, 54, "icon-picker-title", "<title>Home icon · <destination> · <page>/<pages></title>",
                Map.of("destination", name, "page", results.page() + 1, "pages", results.pages()));
        var choices = results.choices();
        if (choices.isEmpty() && query != null && !query.isBlank()) {
            icon(menu, 2, "icon-no-results", Material.PAPER, "<muted>Nᴏ ᴍᴀᴛᴄʜɪɴɢ ɪᴛᴇᴍs</muted>",
                    List.of("<muted>Try a shorter search or an exact Minecraft item ID.</muted>"), Map.of());
        }
        for (int index = 0; index < choices.size(); index++) {
            Material choice = choices.get(index);
            int slot = HomeIcons.slot(index);
            menu.inventory.setItem(slot, MenuItems.configured(config, "icon-choice", choice, "<body><item></body>",
                    List.of("<muted>Click to display this item for your home.</muted>"), messages,
                    Map.of("item", com.dravorax.essentialsdx.messaging.SmallCaps.text(HomeIcons.label(choice))), choice));
            menu.actions.put(slot, p -> saveIcon(p, name, expected, choice));
        }
        button(menu, 0, "back", Material.ARROW, "<aqua>← Bᴀᴄᴋ</aqua>", p -> manage(p, name, expected));
        if (HomeIcons.anyItem(config)) {
            button(menu, 4, "icon-search", Material.SPYGLASS, "<body>Sᴇᴀʀᴄʜ Iᴛᴇᴍs</body>", p -> {
                if (!HomeIcons.canChange(configs.file(FILE), p)) { messages.send(p, "error.no-permission"); return; }
                MenuPresentation.close(messages, p);
                tell(p, "icon-search-hint", "<click:suggest_command:'/home icon <destination> '><body>Click to type an item name.</body></click>", Map.of("destination", name));
            });
        }
        if (expected.icon() != null) {
            button(menu, 8, "reset-icon", Material.LIGHT_GRAY_DYE, "<body>Rᴇsᴇᴛ Iᴄᴏɴ</body>",
                    p -> saveIcon(p, name, expected, null));
        }
        if (results.page() > 0) button(menu, 45, "previous", Material.ARROW, "<body>Previous items</body>",
                p -> iconPicker(p, name, expected, query, results.page() - 1));
        if (results.page() + 1 < results.pages()) button(menu, 53, "next", Material.ARROW, "<body>Next items</body>",
                p -> iconPicker(p, name, expected, query, results.page() + 1));
        MenuPresentation.openItemMenu(messages, player, menu.inventory);
        messages.sound(player, "menu-open", 0.35f, 1.1f);
    }

    private void iconGridAction(Player player, Session grid, String name, LocationRepository.HomeEntry expected,
                                Runnable action) {
        if (grid.pending || !grid.owner.equals(player.getUniqueId())
                || MenuPresentation.currentInventory(messages, player) != grid.inventory) return;
        if (!HomeIcons.canChange(configs.file(FILE), player)) {
            messages.send(player, "error.no-permission");
            MenuPresentation.close(messages, player);
            return;
        }
        if (repository.homeEntry(player.getUniqueId(), name).orElse(null) != expected) {
            changed(player);
            MenuPresentation.close(messages, player);
            return;
        }
        if (!runReviewedAction(player, grid, action) && MenuPresentation.currentInventory(messages, player) == grid.inventory) {
            MenuPresentation.close(messages, player);
        }
    }

    private void saveIcon(Player player, String name, LocationRepository.HomeEntry expected, Material selected) {
        var config = configs.file(FILE);
        if (!browserAllowed(player) || !HomeIcons.canChange(config, player)) { messages.send(player, "error.no-permission"); return; }
        if (selected != null && !HomeIcons.allowed(config, selected)) { changed(player); return; }
        finishSave(player, repository.setHomeIconDurably(player.getUniqueId(), name, expected,
                selected == null ? null : selected.name()), LocationRepository.HomeChange.UPDATED,
                () -> tell(player, "icon-saved", "<lime>Icon updated for <body><destination></body>.</lime>",
                        Map.of("destination", name)));
    }

    private void finishSave(Player player, java.util.concurrent.CompletableFuture<LocationRepository.HomeChange> save,
                            LocationRepository.HomeChange expected, Runnable success) {
        // Keep the reviewed inventory locked against repeat clicks, but never reopen it over a newer menu.
        Inventory reviewed = MenuPresentation.currentInventory(messages, player);
        Session screen = reviewed != null && reviewed.getHolder() instanceof Session session ? session : null;
        if (screen != null) screen.pending = true;
        save.whenComplete((result, failure) -> scheduler.runEntity(player, () -> {
            if (screen != null) screen.pending = false;
            if (failure != null) messages.send(player, "homes.save-failed");
            else if (result != expected) changed(player);
            else success.run();
            if (MenuPresentation.currentInventory(messages, player) == reviewed) {
                if (browserAllowed(player)) open(player); else MenuPresentation.close(messages, player);
            }
        }, () -> { }));
    }

    private void review(Player player, String action, Map<String, ?> values, Consumer<Player> apply) {
        Session menu = session(player, 27, "confirm-title", "<body>Cᴏɴғɪʀᴍ Hᴏᴍᴇ Cʜᴀɴɢᴇ</body>", values);
        icon(menu, 13, action + "-review", Material.PAPER, "<body><destination></body>",
                switch (action) {
                    case "set" -> List.of("<muted>Save this exact location:</muted>", "<body><world> · <x>, <y>, <z></body>");
                    case "rename" -> List.of("<muted>Rename to <body><replacement></body>.</muted>", "<muted>The saved location will not change.</muted>");
                    default -> List.of("<red>Delete this saved home?</red>", "<muted>Your builds and inventory are untouched.</muted>");
                }, values);
        button(menu, 11, "cancel", Material.RED_DYE, "<red>Cᴀɴᴄᴇʟ</red>", this::open);
        button(menu, 15, action.equals("delete") ? "delete-confirm" : "confirm",
                action.equals("delete") ? Material.RED_DYE : Material.LIME_DYE,
                action.equals("delete") ? "<red>Dᴇʟᴇᴛᴇ ʜᴏᴍᴇ</red>" : "<lime>Cᴏɴғɪʀᴍ</lime>", apply);
        show(player, menu);
    }

    private Session session(Player player, int size, String title, String fallback, Map<String, ?> values) {
        return session(player, size, title, fallback, values, "homes-" + (title.equals("title") ? "browser" : title.replace("-title", "")));
    }

    private Session session(Player player, int size, String title, String fallback, Map<String, ?> values, String id) {
        Session session = new Session(player.getUniqueId(), configs.revision());
        session.inventory = MenuPresentation.create(messages, session, size, messages.menuLegacy(configs.file(FILE).getString(title, fallback), values), id);
        return session;
    }
    private void icon(Session menu, int slot, String key, Material fallback, String name, List<String> lore, Map<String, ?> values) {
        menu.inventory.setItem(slot, MenuItems.configured(configs.file(FILE), key, fallback, name, lore, messages, values));
    }
    private void button(Session menu, int slot, String key, Material fallback, String name, Consumer<Player> action) {
        icon(menu, slot, key, fallback, name, List.of(), Map.of()); menu.actions.put(slot, action);
    }
    private void show(Player player, Session menu) {
        var dialogActions = new HashSet<>(menu.actions.keySet());
        dialogActions.removeAll(menu.dialogHiddenSlots);
        MenuPresentation.open(messages, player, menu.inventory, dialogActions, Map.of(), menu.dialogFacts,
                (slot, click) -> activate(player, menu, slot, click));
        messages.sound(player, "menu-open", 0.35f, 1.1f);
    }
    private void changed(Player player) { tell(player, "changed", "<red>Home, access or settings changed. Reopen /homes and review again.</red>", Map.of()); }
    private void tell(Player player, String key, String fallback, Map<String, ?> values) { messages.sendRaw(player, configs.file(FILE).getString("messages." + key, fallback), values); }
    private static Map<String, Object> locationValues(StoredLocation location) { return Map.of("world", location.world(), "x", location.x(), "y", location.y(), "z", location.z()); }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void click(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof Session menu)) return;
        boolean cancelled = event.isCancelled(); event.setCancelled(true);
        if (!cancelled && event.getWhoClicked() instanceof Player player)
            activate(player, menu, event.getRawSlot(), event.getClick());
    }

    private void activate(Player player, Session menu, int slot, ClickType click) {
        if (menu.pending || !menu.owner.equals(player.getUniqueId()) || !browserAllowed(player)
                || (click != ClickType.LEFT && click != ClickType.RIGHT)) return;
        Consumer<Player> action = menu.actions.get(slot);
        if (action == null) return;
        menu.pending = true; menu.right = click.isRightClick();
        MenuTransitions.nextTick(messages, scheduler, player, menu.inventory, () -> {
            menu.pending = false;
            runReviewedAction(player, menu, () -> action.accept(player));
        });
    }

    private boolean runReviewedAction(Player player, Session menu, Runnable action) {
        try {
            if (browserAllowed(player) && configs.revision() == menu.revision) {
                action.run();
                return true;
            }
            changed(player);
        } catch (com.dravorax.essentialsdx.storage.StorageUnavailableException expected) {
            messages.sendRaw(player, "<orange><problem></orange>", Map.of("problem", expected.getMessage()));
        }
        return false;
    }
    @EventHandler(priority = EventPriority.HIGHEST)
    public void drag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof Session) event.setCancelled(true);
    }
    static final class Session implements InventoryHolder {
        final UUID owner; final long revision; final Map<Integer, Consumer<Player>> actions = new HashMap<>();
        final Set<Integer> dialogHiddenSlots = new HashSet<>();
        Inventory inventory; List<Integer> dialogFacts; boolean pending, right;
        Session(UUID owner, long revision) { this.owner = owner; this.revision = revision; }
        @Override public Inventory getInventory() { return inventory; }
    }
}
