package com.dravorax.essentialsdx.menu;

import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.economy.SellService;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

/** Selection previews never own real items. Minecraft retains every stack until a confirmed sale. */
public final class SellMenuController implements Listener {
    private static final String FILE = "modules/economy/sell-menu.yml";
    private static final String CONFIG = "modules/economy/config.yml";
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
        final long revision = configurations.revision();
        final int size = normalizeSize(configurations.file(FILE).getInt("size", 54));
        final Set<Integer> controls = new HashSet<>();
        final int infoSlot = controlSlot(slot("summary", 4, size), size, controls);
        final int confirmSlot = controlSlot(slot("confirm", size - 6, size), size, controls);
        final int cancelSlot = controlSlot(slot("cancel", size - 4, size), size, controls);
        final Set<Integer> depositSlots = safeDepositSlots(size,
                configurations.file(FILE).getIntegerList("deposit-slots"), controls);
        final SellSession session = new SellSession(depositSlots, revision);
        session.owner = player.getUniqueId();
        session.infoSlot = infoSlot;
        session.confirmSlot = confirmSlot;
        session.cancelSlot = cancelSlot;
        final Inventory inventory = Bukkit.createInventory(session, size,
                messages.configuredLegacy(FILE, "title", "Sᴇʟʟ Iᴛᴇᴍs"));
        session.inventory = inventory;
        final ItemStack filler = configuredItem("filler", Material.BLACK_STAINED_GLASS_PANE, Map.of());
        for (int slot = 0; slot < size; slot++) {
            if (configurations.file(FILE).getBoolean("fill-unused-slots", false) && !depositSlots.contains(slot)) {
                inventory.setItem(slot, filler);
            }
        }
        inventory.setItem(session.confirmSlot, configuredItem("confirm", Material.LIME_DYE, Map.of()));
        inventory.setItem(session.cancelSlot, configuredItem("cancel", Material.RED_DYE, Map.of()));
        refresh(session);
        MenuPresentation.openItemMenu(messages, player, inventory);
        messages.sound(player, "menu-open", 0.45f, 1.25f);
    }

    @EventHandler(ignoreCancelled = true)
    public void onClick(final InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof SellSession session)
                || !(event.getWhoClicked() instanceof Player player)) {
            return;
        }
        final int topSize = event.getView().getTopInventory().getSize();
        final int raw = event.getRawSlot();
        event.setCancelled(true); // No vanilla transfer, cursor swap, collection, cloning or drop can occur.
        if (!player.getUniqueId().equals(session.owner)) return;
        if (session.closing || session.returned || session.processing) {
            event.setCancelled(true);
            return;
        }
        if (configurations.revision() != session.revision) {
            closeStaleQuote(player, session);
            return;
        }
        // These actions can move items across slots other than the clicked one.
        // Reject them from both inventories, including clicks in deposit slots.
        if (event.isShiftClick() || event.getClick().isKeyboardClick()
                || event.getClick() == org.bukkit.event.inventory.ClickType.DOUBLE_CLICK
                || event.getClick() == org.bukkit.event.inventory.ClickType.MIDDLE) {
            event.setCancelled(true);
            messages.send(player, "economy.sell-use-drag");
            return;
        }
        if (raw == session.confirmSlot) {
            event.setCancelled(true);
            confirm(player, session);
            return;
        }
        if (raw == session.cancelSlot) {
            event.setCancelled(true);
            closeLater(player, session);
            return;
        }
        if (raw >= 0 && raw < topSize) {
            if (session.selections.remove(raw) != null) { session.inventory.setItem(raw, null); refresh(session); }
            return;
        }
        if (event.getClickedInventory() == player.getInventory() && event.getSlot() >= 0 && event.getSlot() < 36
                && event.getClick().isLeftClick()) {
            final int source = event.getSlot();
            final Integer existing = session.selections.entrySet().stream()
                    .filter(entry -> entry.getValue().source() == source).map(Map.Entry::getKey).findFirst().orElse(null);
            if (existing != null) { session.selections.remove(existing); session.inventory.setItem(existing, null); }
            else {
                ItemStack stack = player.getInventory().getItem(source);
                int target = session.depositSlots.stream().sorted().filter(slot -> !session.selections.containsKey(slot))
                        .findFirst().orElse(-1);
                if (stack == null || selling.price(stack).signum() <= 0 || target < 0) return;
                session.selections.put(target, new Selection(source, stack.clone()));
                session.inventory.setItem(target, stack.clone());
            }
            refresh(session);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onDrag(final InventoryDragEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof SellSession session)) {
            return;
        }
        event.setCancelled(true); // Dragging is not a deposit; use inventory clicks to select.
        if (session.closing || session.returned || session.processing) {
            event.setCancelled(true);
            return;
        }
        final int topSize = event.getView().getTopInventory().getSize();
        if (event.getRawSlots().stream().anyMatch(slot -> slot < topSize && !session.depositSlots.contains(slot))) {
            event.setCancelled(true);
            return;
        }
        if (event.getWhoClicked() instanceof Player player) {
            scheduleRefresh(player, session);
        }
    }

    @EventHandler
    public void onClose(final InventoryCloseEvent event) {
        if (!(event.getInventory().getHolder() instanceof SellSession session)
                || !(event.getPlayer() instanceof Player player) || session.returned) {
            return;
        }
        session.returned = true;
        session.selections.clear();
        for (final int slot : session.depositSlots) {
            session.inventory.setItem(slot, null);
        }
    }

    private void confirm(final Player player, final SellSession session) {
        if (!player.hasPermission("essentialsdx.command.sell")) {
            messages.send(player, "error.no-permission");
            closeLater(player, session);
            return;
        }
        if (!configurations.file(CONFIG).getBoolean("enabled", true)
                || !configurations.file(CONFIG).getBoolean("commands.sell", true)) {
            messages.send(player, "economy.selling-disabled");
            closeLater(player, session);
            return;
        }
        if (configurations.revision() != session.revision) {
            closeStaleQuote(player, session);
            return;
        }
        session.processing = true;
        selling.sellAsync(player, () -> selectedNative(player, session), "essentialsdx.command.sell",
                () -> !session.returned && player.getOpenInventory().getTopInventory().getHolder() == session
                        && configurations.revision() == session.revision,
                player::closeInventory, sale -> {
        session.processing = false;
        if (!sale.successful()) {
            if (sale.hasNoItems()) {
                messages.send(player, "economy.nothing-to-sell");
            } else {
                messages.send(player, "economy.failed", Map.of("reason", sale.error()));
            }
            messages.sound(player, "error", 0.5f, 0.8f);
            // Preserve any durable recovery message, then discard the old quote.
            if (configurations.revision() != session.revision) closeLater(player, session);
            else if (!session.returned) refresh(session);
            return;
        }
        messages.send(player, "economy.sold", Map.of(
                "items", sale.items(), "amount", selling.format(sale.total()),
                "balance", selling.format(sale.balance())));
        messages.sound(player, "success", 0.55f, 1.35f);
        closeLater(player, session);
        });
    }

    private void closeStaleQuote(final Player player, final SellSession session) {
        messages.send(player, "economy.failed", Map.of("reason", "Selling settings changed. Reopen /sell and review the new quote."));
        messages.sound(player, "error", 0.5f, 0.8f);
        closeLater(player, session);
    }

    private void closeLater(final Player player, final SellSession session) {
        session.closing = true;
        scheduler.runLaterEntity(player, () -> {
            if (!session.returned && player.getOpenInventory().getTopInventory().getHolder() == session) {
                player.closeInventory();
            }
        }, () -> { }, 1L);
    }

    private void scheduleRefresh(final Player player, final SellSession session) {
        if (session.refreshQueued) return;
        session.refreshQueued = true;
        scheduler.runLaterEntity(player, () -> {
            session.refreshQueued = false;
            if (!session.closing && !session.returned
                    && configurations.revision() == session.revision
                    && player.getOpenInventory().getTopInventory().getHolder() == session) {
                refresh(session);
            }
        }, () -> { }, 1L);
    }

    private void refresh(final SellSession session) {
        final SellService.Quote quote = selling.quote(deposited(session));
        session.inventory.setItem(session.infoSlot, configuredItem("summary", Material.GOLD_INGOT, Map.of(
                "items", quote.items(), "stacks", quote.stacks(), "value", selling.format(quote.total()))));
    }

    private List<ItemStack> deposited(final SellSession session) {
        return session.selections.values().stream().map(Selection::expected).toList();
    }

    private List<ItemStack> selectedNative(Player player, SellSession session) {
        var result = new ArrayList<ItemStack>();
        for (Selection selected : session.selections.values()) {
            ItemStack actual = player.getInventory().getItem(selected.source());
            if (!selected.expected().equals(actual)) throw new IllegalStateException("Selected inventory changed; reopen the menu.");
            result.add(actual);
        }
        return result;
    }

    private record Selection(int source, ItemStack expected) { }

    private ItemStack configuredItem(final String key, final Material fallback, final Map<String, ?> values) {
        final Material selected = material(configurations.file(FILE).getString(key + "-material", fallback.name()), fallback);
        final ItemStack stack = new ItemStack(selected);
        final ItemMeta meta = stack.getItemMeta();
        meta.setDisplayName(messages.menuLegacy(configurations.file(FILE).getString(key + "-name", key), values));
        final List<String> lore = configurations.file(FILE).getStringList(key + "-lore");
        if (!lore.isEmpty()) {
            meta.setLore(lore.stream().map(line -> messages.menuLegacy(line, values)).toList());
        }
        stack.setItemMeta(meta);
        return stack;
    }

    private int slot(final String key, final int fallback, final int size) {
        return Math.max(0, Math.min(size - 1, configurations.file(FILE).getInt(key + "-slot", fallback)));
    }

    private static Material material(final String configured, final Material fallback) {
        final Material material = Material.matchMaterial(configured == null ? "" : configured);
        return material == null || !material.isItem() ? fallback : material;
    }

    private static int normalizeSize(final int configured) {
        final int clamped = Math.max(27, Math.min(54, configured));
        return clamped - clamped % 9;
    }

    static int controlSlot(final int requested, final int size, final Set<Integer> occupied) {
        final int clamped = Math.max(0, Math.min(size - 1, requested));
        if (occupied.add(clamped)) {
            return clamped;
        }
        for (int candidate = size - 1; candidate >= 0; candidate--) {
            if (occupied.add(candidate)) {
                return candidate;
            }
        }
        throw new IllegalArgumentException("No free control slot");
    }

    static Set<Integer> safeDepositSlots(final int size, final List<Integer> configured,
                                         final Set<Integer> controls) {
        final Set<Integer> slots = new HashSet<>();
        for (final int slot : configured) {
            if (slot >= 0 && slot < size && !controls.contains(slot)) {
                slots.add(slot);
            }
        }
        if (slots.isEmpty()) {
            for (final int slot : List.of(10, 11, 12, 13, 14, 15, 16, 19, 20, 21, 22, 23, 24, 25,
                    28, 29, 30, 31, 32, 33, 34)) {
                if (slot < size && !controls.contains(slot)) {
                    slots.add(slot);
                }
            }
        }
        return Set.copyOf(slots);
    }

    private static final class SellSession implements InventoryHolder {
        private final Set<Integer> depositSlots;
        private final long revision;
        private java.util.UUID owner;
        private final Map<Integer, Selection> selections = new java.util.LinkedHashMap<>();
        private Inventory inventory;
        private int infoSlot;
        private int confirmSlot;
        private int cancelSlot;
        private boolean returned;
        private boolean closing;
        private boolean processing;
        private boolean refreshQueued;

        private SellSession(final Set<Integer> depositSlots, final long revision) {
            this.depositSlots = Set.copyOf(depositSlots);
            this.revision = revision;
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }
}
