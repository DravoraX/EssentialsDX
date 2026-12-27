package com.dravorax.essentialsdx.menu;

import com.dravorax.essentialsdx.command.CommandContext;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import com.dravorax.essentialsdx.settings.PlayerPreferences;
import com.dravorax.essentialsdx.settings.Preference;
import com.dravorax.essentialsdx.settings.Preference.Group;
import com.dravorax.essentialsdx.settings.SettingsEffects;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;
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

public final class SettingsMenuController implements Listener {
    public static final String MENU = "modules/settings/menu.yml";
    public static final String PERMISSION = "essentialsdx.command.settings";
    private final ConfigurationManager configs;
    private final PlatformScheduler scheduler;
    private final PlayerPreferences preferences;
    private final SettingsEffects effects;
    private final MessageService messages;
    private final Predicate<Player> authoritative;

    public SettingsMenuController(ConfigurationManager configs, PlatformScheduler scheduler,
                                  PlayerPreferences preferences, SettingsEffects effects, MessageService messages) {
        this(configs, scheduler, preferences, effects, messages, player -> true);
    }

    public SettingsMenuController(ConfigurationManager configs, PlatformScheduler scheduler,
                                  PlayerPreferences preferences, SettingsEffects effects, MessageService messages,
                                  Predicate<Player> authoritative) {
        this.configs = configs;
        this.scheduler = scheduler;
        this.preferences = preferences;
        this.effects = effects;
        this.messages = messages;
        this.authoritative = authoritative;
    }

    public boolean command(CommandContext command) {
        if (command.arguments().length != 0) {
            messages.send(command.sender(), "error.invalid-arguments", Map.of("usage", "/settings"));
            return true;
        }
        command.player().ifPresent(player -> scheduler.runEntity(player, () -> openWhenReady(player), () -> { }));
        return true;
    }

    private void openWhenReady(Player player) {
        if (!allowed(player)) return;
        if (preferences.ready(player.getUniqueId())) {
            open(player, null);
            return;
        }
        var previous = MenuPresentation.currentInventory(messages, player);
        preferences.refresh(player.getUniqueId()).whenComplete((ready, failure) -> scheduler.runEntity(player, () -> {
            if (!allowed(player) || MenuPresentation.currentInventory(messages, player) != previous) return;
            if (failure == null && Boolean.TRUE.equals(ready)) open(player, null);
            else messages.sendRaw(player, configs.file(MENU).getString("save-unavailable",
                    "<muted>Settings are still loading. Try again.</muted>"));
        }, () -> { }));
    }

    private boolean allowed(Player player) {
        var config = configs.file(PlayerPreferences.CONFIG);
        return player.isOnline() && authoritative.test(player) && player.hasPermission(PERMISSION) && config.getBoolean("enabled", true)
                && config.getBoolean("commands.settings", true);
    }

    private void open(Player player, Group group) {
        if (!allowed(player) || !preferences.ready(player.getUniqueId())) return;
        var config = configs.file(MENU);
        var screen = new Screen(player.getUniqueId(), configs.revision());
        String key = group == null ? "main" : group.key();
        String title = config.getString(key + "-title", "<title>" + (group == null ? "Settings" : group.key()) + "</title>");
        screen.inventory = MenuPresentation.create(messages, screen, 36, messages.menuLegacy(title, Map.of()), "settings-" + key);
        var spots = MenuSlots.controls(config, 36, Map.of("chat", 10, "notifications", 13, "privacy", 16,
                "visuals", 19, "world", 22, "scoreboard", 25, "back", 31));
        if (group == null) {
            for (Group section : Group.values()) {
                button(screen, spots.get(section.key()), section.key(), section.icon, "<heading>" + section.key() + "</heading>",
                        List.of(), Map.of(), () -> open(player, section));
            }
        } else {
            var defaults = new LinkedHashMap<String, Integer>();
            defaults.put("back", 31);
            int next = 10;
            for (var option : Preference.values()) {
                if (option.group == group) {
                    defaults.put("option-" + option.key(), next);
                    next += 3;
                }
            }
            spots = MenuSlots.controls(config, 36, defaults);
            for (var option : Preference.values()) {
                if (option.group != group) continue;
                var optionValues = Map.of("state", preferences.on(player.getUniqueId(), option)
                        ? config.getString("on", "On") : config.getString("off", "Off"));
                boolean exposed = canChange(player, option);
                var fallback = exposed ? List.of("<muted>" + option.detail + "</muted>", "<aqua>Select to change.</aqua>")
                        : List.of(blocked(option));
                button(screen, spots.get("option-" + option.key()), "option-" + option.key(), option.icon,
                        "<body>" + option.label + "</body> <muted>· <state></muted>", fallback, optionValues,
                        () -> toggle(player, screen, group, option));
            }
            button(screen, spots.get("back"), "back", Material.ARROW, "<body>Back</body>", List.of(), Map.of(), () -> open(player, null));
        }
        MenuPresentation.open(messages, player, screen.inventory, screen.actions.keySet(),
                (slot, click) -> select(player, screen, slot, click));
        messages.sound(player, "menu-open", .35f, 1.2f);
    }

    private String blocked(Preference option) {
        var menu = configs.file(MENU);
        return option == Preference.SCOREBOARD ? menu.getString("sidebar-unavailable", "<muted>The sidebar is unavailable here.</muted>")
                : menu.getString("option-unavailable", "<muted>This option is unavailable here.</muted>");
    }

    private boolean canChange(Player player, Preference option) {
        return preferences.available(option)
                && (option != Preference.SCOREBOARD || effects.sidebarAvailable(player))
                && (option != Preference.MOB_SPAWNS || player.hasPermission(SettingsEffects.MOB_PERMISSION));
    }

    private void toggle(Player player, Screen screen, Group group, Preference option) {
        if (!canChange(player, option)) {
            messages.sendRaw(player, blocked(option));
            return;
        }
        if (screen.saving) return;
        screen.saving = true;
        UUID id = player.getUniqueId();
        boolean current = preferences.on(id, option);
        preferences.change(id, option, current, !current).whenComplete((changed, failure) ->
                scheduler.runEntity(player, () -> {
                    screen.saving = false;
                    if (failure != null || !Boolean.TRUE.equals(changed)) {
                        messages.sendRaw(player, configs.file(MENU).getString("save-unavailable", "<muted>Setting could not be saved. Try again.</muted>"));
                    } else if (option == Preference.SCOREBOARD) effects.refreshSidebar(player);
                    if (allowed(player) && MenuPresentation.currentInventory(messages, player) == screen.inventory) open(player, group);
                }, () -> { }));
    }

    private void button(Screen screen, int slot, String key, Material material, String label,
                        List<String> detail, Map<String, ?> values, Runnable action) {
        screen.inventory.setItem(slot, MenuItems.configured(configs.file(MENU), key, material, label, detail, messages, values));
        screen.actions.put(slot, action);
    }

    private void select(Player player, Screen screen, int slot, ClickType click) {
        Runnable action = screen.actions.get(slot);
        if (click != ClickType.LEFT || action == null || !screen.owner.equals(player.getUniqueId())) return;
        MenuTransitions.nextTick(messages, scheduler, player, screen.inventory, () -> {
            if (allowed(player) && screen.revision == configs.revision()) action.run();
        });
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void click(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof Screen screen)) return;
        boolean cancelled = event.isCancelled();
        event.setCancelled(true);
        if (!cancelled && event.getWhoClicked() instanceof Player player) select(player, screen, event.getRawSlot(), event.getClick());
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void drag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof Screen) event.setCancelled(true);
    }

    private static final class Screen implements InventoryHolder {
        final UUID owner;
        final long revision;
        final Map<Integer, Runnable> actions = new LinkedHashMap<>();
        Inventory inventory;
        boolean saving;

        Screen(UUID owner, long revision) { this.owner = owner; this.revision = revision; }
        @Override public Inventory getInventory() { return inventory; }
    }
}
