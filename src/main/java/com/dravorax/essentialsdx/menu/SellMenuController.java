package com.dravorax.essentialsdx.menu;

import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.economy.SellService;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.CraftingInventory;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;

/** The chest displays selected stacks while the native inventory keeps them until sale. */
public final class SellMenuController implements Listener {
    private static final String FILE = "modules/economy/sell-menu.yml";
    private static final String CONFIG = "modules/economy/config.yml";
    private static final String PERMISSION = "essentialsdx.command.sell";
    private static final int SIZE = 54;
    private static final int CONFIRM_SLOT = SIZE - 1;
    private static final Method CLOSE_REASON = findCloseReason();
    private final ConfigurationManager configurations;
    private final MessageService messages;
    private final PlatformScheduler scheduler;
    private final SellService selling;

    public SellMenuController(final ConfigurationManager configurations, final MessageService messages,
                              final PlatformScheduler scheduler, final SellService selling) {
        this.configurations = configurations;
        this.messages = messages;
        this.scheduler = scheduler;
        this.selling = selling;
    }

    public void open(final Player player) {
        final SellSession session = new SellSession(player.getUniqueId(), configurations.revision());
        session.inventory = Bukkit.createInventory(session, SIZE,
                messages.configuredLegacy(FILE, "title", "Sell Items · Close to sell"));
        refreshConfirm(session);
        MenuPresentation.openItemMenu(messages, player, session.inventory);
        messages.sound(player, "menu-open", 0.45f, 1.25f);
    }

    @EventHandler(ignoreCancelled = true)
    public void onClick(final InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof SellSession session)
                || !(event.getWhoClicked() instanceof Player player)) {
            return;
        }
        // All displayed stacks are previews. Vanilla actions must never take or transfer them.
        event.setCancelled(true);
        if (!player.getUniqueId().equals(session.owner) || session.closed || session.confirmRequested) {
            return;
        }

        final ClickType click = event.getClick();
        final int slot = event.getRawSlot();
        if (slot == CONFIRM_SLOT) {
            if ((click == ClickType.LEFT || click == ClickType.RIGHT) && !session.selections.isEmpty()) {
                session.confirmRequested = true;
                scheduler.runLaterEntity(player, () -> {
                    if (!session.closed && player.getOpenInventory().getTopInventory().getHolder() == session) {
                        player.closeInventory();
                    }
                }, () -> { }, 1L);
            }
            return;
        }

        if (click != ClickType.LEFT && click != ClickType.SHIFT_LEFT && click != ClickType.SHIFT_RIGHT
                && !(click == ClickType.RIGHT && slot >= 0 && slot < CONFIRM_SLOT)) {
            return;
        }
        if (slot >= 0 && slot < CONFIRM_SLOT) {
            if (session.selections.remove(slot) != null) {
                session.inventory.setItem(slot, null);
                refreshConfirm(session);
            }
        } else if (event.getClickedInventory() == player.getInventory()
                && event.getSlot() >= 0 && event.getSlot() < 36) {
            toggleStack(player, session, event.getSlot());
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onDrag(final InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof SellSession) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onClose(final InventoryCloseEvent event) {
        if (!(event.getInventory().getHolder() instanceof SellSession session)
                || !(event.getPlayer() instanceof Player player)
                || !player.getUniqueId().equals(session.owner) || session.closed) {
            return;
        }
        session.closed = true;
        if (session.selections.isEmpty() || !canSubmitClose(event, session.confirmRequested)) {
            return;
        }

        final List<Selection> selections = List.copyOf(session.selections.values());
        // Close fires while Bukkit is still replacing the view. Check the settled owner
        // state on the next tick before accepting a sale from a chest close.
        scheduler.runLaterEntity(player, () -> submit(player, session.revision, selections), () -> { }, 1L);
    }

    private void toggleStack(final Player player, final SellSession session, final int source) {
        final Integer selectedSlot = session.selections.entrySet().stream()
                .filter(entry -> entry.getValue().source() == source)
                .map(Map.Entry::getKey).findFirst().orElse(null);
        if (selectedSlot != null) {
            session.selections.remove(selectedSlot);
            session.inventory.setItem(selectedSlot, null);
        } else {
            final ItemStack stack = player.getInventory().getItem(source);
            if (stack == null || selling.price(stack).signum() <= 0) {
                return;
            }
            int topSlot = 0;
            while (session.selections.containsKey(topSlot)) {
                topSlot++;
            }
            final ItemStack expected = stack.clone();
            session.selections.put(topSlot, new Selection(source, expected));
            session.inventory.setItem(topSlot, stack.clone());
        }
        refreshConfirm(session);
    }

    private void submit(final Player player, final long revision, final List<Selection> selections) {
        if (!player.isOnline() || player.isDead()) {
            return;
        }
        // The native inventory has a 2×2 crafting grid and one output slot.
        final Inventory current = player.getOpenInventory().getTopInventory();
        if (!(current instanceof CraftingInventory) || current.getSize() != 5) {
            return;
        }
        if (!player.hasPermission(PERMISSION)) {
            messages.send(player, "error.no-permission");
            return;
        }
        if (!configurations.file(CONFIG).getBoolean("enabled", true)
                || !configurations.file(CONFIG).getBoolean("commands.sell", true) || !selling.enabled()) {
            messages.send(player, "economy.selling-disabled");
            return;
        }
        if (configurations.revision() != revision) {
            saleFailed(player, "Selling settings changed. Reopen /sell to see the new prices.");
            return;
        }
        if (selectedNative(player, selections).isEmpty()) {
            saleFailed(player, "Selected items changed. Reopen /sell and select them again.");
            return;
        }

        selling.sellAsync(player, () -> selectedNative(player, selections), PERMISSION,
                () -> player.isOnline() && !player.isDead() && configurations.revision() == revision,
                () -> { }, sale -> {
                    if (!sale.successful()) {
                        if (sale.hasNoItems()) {
                            messages.send(player, "economy.nothing-to-sell");
                            messages.sound(player, "error", 0.5f, 0.8f);
                        } else {
                            saleFailed(player, sale.error());
                        }
                        return;
                    }
                    messages.send(player, "economy.sold", Map.of(
                            "items", sale.items(), "amount", selling.format(sale.total()),
                            "balance", selling.format(sale.balance())));
                    messages.sound(player, "success", 0.55f, 1.35f);
                });
    }

    private void saleFailed(final Player player, final String reason) {
        messages.send(player, "economy.failed", Map.of("reason", reason));
        messages.sound(player, "error", 0.5f, 0.8f);
    }

    private void refreshConfirm(final SellSession session) {
        final SellService.Quote quote = selling.quote(session.selections.values().stream()
                .map(Selection::expected).toList());
        final Map<String, ?> values = Map.of(
                "items", quote.items(), "stacks", quote.stacks(), "value", selling.format(quote.total()));
        final var config = configurations.file(FILE);
        final Material material = Material.matchMaterial(config.getString("confirm-material", "LIME_DYE"));
        final ItemStack button = new ItemStack(material != null && !material.isAir() && material.isItem() ? material : Material.LIME_DYE);
        final var meta = button.getItemMeta();
        meta.setDisplayName(messages.menuLegacy(config.getString("confirm-name", "<lime>Sell Items</lime>"), values));
        final List<String> lore = new ArrayList<>();
        lore.add(config.getString("quote-line", "<muted>Sale total</muted> <lime><value></lime>"));
        lore.addAll(config.getStringList("confirm-lore"));
        lore.add(config.getString("close-hint", "<muted>Click or close to sell.</muted>"));
        meta.setLore(lore.stream().map(line -> messages.menuLegacy(line, values)).toList());
        button.setItemMeta(meta);
        session.inventory.setItem(CONFIRM_SLOT, button);
    }

    private static List<ItemStack> selectedNative(final Player player, final List<Selection> selections) {
        final List<ItemStack> result = new ArrayList<>(selections.size());
        for (final Selection selected : selections) {
            final ItemStack actual = player.getInventory().getItem(selected.source());
            if (!selected.expected().equals(actual)) {
                return List.of();
            }
            result.add(actual);
        }
        return result;
    }

    private static Method findCloseReason() {
        try {
            return InventoryCloseEvent.class.getMethod("getReason");
        } catch (NoSuchMethodException unavailableOnSpigot) {
            return null;
        }
    }

    private static boolean canSubmitClose(final InventoryCloseEvent event, final boolean confirmed) {
        if (CLOSE_REASON == null) {
            return true;
        }
        try {
            final Enum<?> reason = (Enum<?>) CLOSE_REASON.invoke(event);
            return reason != null && (reason.name().equals("PLAYER")
                    || confirmed && reason.name().equals("PLUGIN"));
        } catch (ReflectiveOperationException unavailable) {
            return false;
        }
    }

    private record Selection(int source, ItemStack expected) { }

    private static final class SellSession implements InventoryHolder {
        private final UUID owner;
        private final long revision;
        private final Map<Integer, Selection> selections = new LinkedHashMap<>();
        private Inventory inventory;
        private boolean confirmRequested;
        private boolean closed;

        private SellSession(final UUID owner, final long revision) {
            this.owner = owner;
            this.revision = revision;
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }
}
