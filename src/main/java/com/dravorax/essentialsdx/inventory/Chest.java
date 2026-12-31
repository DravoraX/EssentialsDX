package com.dravorax.essentialsdx.inventory;

import com.dravorax.essentialsdx.menu.MenuItems;
import com.dravorax.essentialsdx.menu.MenuPresentation;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.util.*;
import java.util.function.*;
import org.bukkit.*;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.inventory.*;
import org.bukkit.inventory.*;

/** Native chest screens only. Nothing in the top inventory is ever transferable. */
final class Chest implements InventoryHolder {
    final Player viewer;
    final Inventory inventory;
    private final MessageService messages;
    private final ConfigurationSection config;
    private Consumer<InventoryClickEvent> click = ignored -> {};
    private Runnable close = () -> {};
    private boolean closed;

    Chest(Player viewer, MessageService messages, ConfigurationSection config, String title, int size) {
        this.viewer = viewer;
        this.messages = messages;
        this.config = config;
        inventory = Bukkit.createInventory(this, size, messages.legacy(title, Map.of()));
    }

    @Override public Inventory getInventory() { return inventory; }
    boolean current() {
        return !closed && viewer.isOnline() && viewer.getOpenInventory().getTopInventory().getHolder() == this;
    }

    void show(Consumer<InventoryClickEvent> handler, Runnable onClose) {
        click = handler;
        close = onClose;
        MenuPresentation.openItemMenu(messages, viewer, inventory);
        messages.sound(viewer, "menu-open", 0.4f, 1.25f);
    }

    void later(PlatformScheduler scheduler, Runnable action) {
        scheduler.runLaterEntity(viewer, () -> { if (current()) action.run(); }, () -> {}, 1L);
    }

    void button(int slot, String key, Material icon, String name, Map<String, ?> values, String... lore) {
        inventory.setItem(slot, MenuItems.configured(config, "menu." + key, icon, name,
                List.of(lore), messages, values));
    }

    void trim(int start, int end) {
        var pane = MenuItems.configured(config, "menu.trim", Material.GRAY_STAINED_GLASS_PANE,
                " ", List.of(), messages, Map.of());
        for (int slot = start; slot <= end; slot++) inventory.setItem(slot, pane);
    }

    static final class Events implements Listener {
        @EventHandler(priority = EventPriority.HIGHEST)
        public void click(InventoryClickEvent event) {
            if (!(event.getView().getTopInventory().getHolder() instanceof Chest chest)) return;
            boolean previous = event.isCancelled();
            event.setCancelled(true);
            if (previous || event.getWhoClicked() != chest.viewer || !chest.current()) return;
            switch (event.getClick()) {
                case LEFT, RIGHT, SHIFT_LEFT, SHIFT_RIGHT -> chest.click.accept(event);
                default -> { }
            }
        }

        @EventHandler(priority = EventPriority.HIGHEST)
        public void drag(InventoryDragEvent event) {
            if (event.getView().getTopInventory().getHolder() instanceof Chest) event.setCancelled(true);
        }

        @EventHandler
        public void close(InventoryCloseEvent event) {
            if (event.getInventory().getHolder() instanceof Chest chest
                    && event.getPlayer() == chest.viewer && !chest.closed) {
                chest.closed = true;
                chest.close.run();
            }
        }
    }
}
