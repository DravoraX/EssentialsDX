package com.dravorax.essentialsdx.menu;

import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import java.util.List;
import java.util.Map;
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
import org.bukkit.inventory.meta.ItemMeta;

public final class WelcomeMenuController implements Listener {
    private static final String FILE = "modules/joinquit/welcome-menu.yml";
    private final ConfigurationManager configurations;
    private final MessageService messages;
    private final com.dravorax.essentialsdx.platform.PlatformScheduler scheduler;

    public WelcomeMenuController(final ConfigurationManager configurations, final MessageService messages,
                               final com.dravorax.essentialsdx.platform.PlatformScheduler scheduler) {
        this.configurations = configurations;
        this.messages = messages;
        this.scheduler = scheduler;
    }

    public void open(final Player player) {
        // The join timer may fire after the player has already opened a different menu.
        var current = MenuPresentation.currentInventory(messages, player);
        if (current != null && current.getType() != org.bukkit.event.inventory.InventoryType.CRAFTING) return;
        final int configured = configurations.file(FILE).getInt("size", 27);
        final int size = Math.max(27, Math.min(54, configured - configured % 9));
        final String server = configurations.file("config.yml").getString("branding.server-name", "Your Network");
        final Session holder = new Session();
        final Inventory inventory = MenuPresentation.create(messages, holder, size, messages.menuLegacy(
                configurations.file(FILE).getString("title", "<bold>Welcome to <server></bold>"),
                Map.of("server", server)), "welcome");
        holder.inventory = inventory;
        final ItemStack filler = item("filler", Material.BLACK_STAINED_GLASS_PANE, Map.of("server", server));
        for (int slot = 0; configurations.file(FILE).getBoolean("fill-unused-slots", false) && slot < size; slot++) {
            inventory.setItem(slot, filler);
        }
        inventory.setItem(slot("info", 11, size), item("info", Material.COMPASS, Map.of("server", server)));
        final int rules = slot("rules", 13, size);
        inventory.setItem(rules, item("rules", Material.WRITABLE_BOOK, Map.of("server", server)));
        holder.rulesSlot = rules;
        holder.beginSlot = slot("begin", 15, size);
        inventory.setItem(holder.beginSlot, item("begin", Material.LIME_DYE, Map.of("server", server)));
        MenuPresentation.open(messages, player, inventory, List.of(holder.rulesSlot, holder.beginSlot),
                (slot, click) -> select(player, holder, slot));
        messages.sound(player, "menu-open", 0.5f, 1.2f);
    }

    @EventHandler(ignoreCancelled = true)
    public void onClick(final InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof Session session)) {
            return;
        }
        event.setCancelled(true);
        if (event.getWhoClicked() instanceof Player player) select(player, session, event.getRawSlot());
    }

    private void select(Player player, Session session, int slot) {
        final boolean rules = slot == session.rulesSlot;
        if (rules || slot == session.beginSlot) {
            MenuTransitions.nextTick(messages, scheduler, player, session.inventory, () -> {
                MenuPresentation.close(messages, player);
                if (rules) {
                    if (!player.hasPermission("essentialsdx.command.rules")) {
                        messages.send(player, "error.no-permission");
                        return;
                    }
                    if (!configurations.file("modules/player/config.yml").getBoolean("enabled", true)
                            || !configurations.file("modules/player/config.yml").getBoolean("commands.rules", true)) {
                        messages.send(player, "error.module-disabled", Map.of("module", "player"));
                        return;
                    }
                    messages.sendRaw(player, configurations.file("modules/player/rules.yml")
                            .getString("title", "<bold>Rules</bold>"));
                    configurations.file("modules/player/rules.yml").getStringList("lines")
                            .forEach(line -> messages.sendRaw(player, line));
                }
            });
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onDrag(final InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof Session) {
            event.setCancelled(true);
        }
    }

    private ItemStack item(final String key, final Material fallback, final Map<String, ?> values) {
        final Material selected = Material.matchMaterial(configurations.file(FILE)
                .getString(key + "-material", fallback.name()));
        final ItemStack stack = new ItemStack(selected == null || !selected.isItem() ? fallback : selected);
        final ItemMeta meta = stack.getItemMeta();
        meta.setDisplayName(messages.menuLegacy(configurations.file(FILE)
                .getString(key + "-name", key.equals("filler") ? " " : key), values));
        final List<String> lore = configurations.file(FILE).getStringList(key + "-lore");
        if (!lore.isEmpty()) {
            meta.setLore(lore.stream().map(line -> messages.menuLegacy(line, values)).toList());
        }
        stack.setItemMeta(meta);
        return stack;
    }

    private int slot(final String key, final int fallback, final int size) {
        return MenuSlots.controls(configurations.file(FILE), size, Map.of("info", 11, "rules", 13, "begin", 15)).get(key);
    }

    private static final class Session implements InventoryHolder {
        private Inventory inventory;
        private int rulesSlot = -1;
        private int beginSlot = -1;

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }
}
