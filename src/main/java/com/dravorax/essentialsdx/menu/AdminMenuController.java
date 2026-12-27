package com.dravorax.essentialsdx.menu;

import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.module.ModuleManager;
import com.dravorax.essentialsdx.module.ModuleManager.Module;
import java.util.List;
import java.util.Locale;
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

public final class AdminMenuController implements Listener {
    private static final String FILE = "modules/core/admin-menu.yml";
    private final ConfigurationManager configurations;
    private final ModuleManager modules;
    private final MessageService messages;
    private final com.dravorax.essentialsdx.platform.PlatformScheduler scheduler;
    private final java.util.Set<java.util.UUID> saving = java.util.concurrent.ConcurrentHashMap.newKeySet();

    public AdminMenuController(final ConfigurationManager configurations, final ModuleManager modules,
                               final MessageService messages,
                               final com.dravorax.essentialsdx.platform.PlatformScheduler scheduler) {
        this.configurations = configurations;
        this.modules = modules;
        this.messages = messages;
        this.scheduler = scheduler;
    }

    public void open(final Player player) {
        openPage(player, 0);
    }

    private void openPage(final Player player, final int requestedPage) {
        if (!player.hasPermission("essentialsdx.admin.admin") || !player.hasPermission("essentialsdx.command.essentialsdx")) {
            messages.send(player, "error.no-permission");
            return;
        }
        final int configured = configurations.file(FILE).getInt("size", 54);
        final int size = Math.max(27, Math.min(54, configured - configured % 9));
        final Session holder = new Session();
        final Inventory inventory = MenuPresentation.create(messages, holder, size,
                messages.configuredLegacy(FILE, "title", "EssentialsDX Admin"), "admin");
        holder.inventory = inventory;
        final ItemStack filler = item(material("filler-material", Material.BLACK_STAINED_GLASS_PANE), " ", List.of(),
                Map.of());
        for (int slot = 0; configurations.file(FILE).getBoolean("fill-unused-slots", false) && slot < size; slot++) {
            inventory.setItem(slot, filler);
        }
        final var controls = MenuSlots.controls(configurations.file(FILE), size,
                Map.of("header", 4, "close", 49, "previous", 45, "next", 53));
        final int closeSlot = controls.get("close");
        holder.closeSlot = closeSlot;
        final int headerSlot = controls.get("header");
        final java.util.LinkedHashSet<Integer> positions = new java.util.LinkedHashSet<>();
        configurations.file(FILE).getIntegerList("module-slots").stream()
                .filter(index -> index >= 0 && index < size && !controls.containsValue(index))
                .forEach(positions::add);
        for (int index = 0; index < size; index++) {
            if (!controls.containsValue(index)) { positions.add(index); }
        }
        final int pages = (Module.values().length + positions.size() - 1) / positions.size();
        final int page = Math.max(0, Math.min(pages - 1, requestedPage));
        holder.page = page;
        final var available = positions.iterator();
        for (int index = page * positions.size(); index < Module.values().length; index++) {
            if (!available.hasNext()) {
                break;
            }
            final int slot = available.next();
            final Module module = Module.values()[index];
            final boolean enabled = modules.enabled(module);
            final String id = module.name().toLowerCase(Locale.ROOT);
            final String display = com.dravorax.essentialsdx.messaging.SmallCaps.text(configurations.file(FILE)
                    .getString("module-labels." + id, module.name().replace('_', ' ')));
            final Map<String, Object> values = Map.of(
                    "module", display,
                    "status", enabled ? "Eɴᴀʙʟᴇᴅ" : "Dɪsᴀʙʟᴇᴅ",
                    "file", module.configurationFile(),
                    "description", configurations.file(FILE).getString("module-descriptions." + id, "Choose whether this feature is available."));
            inventory.setItem(slot, item(
                    material(enabled ? "module-materials." + module.name().toLowerCase(Locale.ROOT) : "disabled-material",
                            enabled ? Material.LIME_DYE : Material.RED_DYE),
                    configurations.file(FILE).getString(enabled ? "enabled-name" : "disabled-name", "<module>"),
                    configurations.file(FILE).getStringList("module-lore"), values));
            holder.actions.put(slot, module);
        }
        inventory.setItem(headerSlot, item(Material.NETHER_STAR,
                configurations.file(FILE).getString("header-name", "<aqua><bold>Mᴏᴅᴜʟᴇ Cᴏɴᴛʀᴏʟ</bold></aqua>"),
                configurations.file(FILE).getStringList("header-lore"),
                Map.of("enabled", modules.states().values().stream().filter(Boolean::booleanValue).count(),
                        "total", modules.states().size())));
        inventory.setItem(closeSlot, item(material("close-material", Material.BARRIER),
                configurations.file(FILE).getString("close-name", "<red>Close</red>"),
                configurations.file(FILE).getStringList("close-lore"), Map.of()));
        if (page > 0) {
            holder.previous = controls.get("previous");
            inventory.setItem(holder.previous, item(Material.ARROW, "<aqua>← Pʀᴇᴠɪᴏᴜs ᴍᴏᴅᴜʟᴇs</aqua>",
                    List.of("<muted>Page <page> / <pages></muted>"), Map.of("page", page, "pages", pages)));
        }
        if (page + 1 < pages) {
            holder.next = controls.get("next");
            inventory.setItem(holder.next, item(Material.ARROW, "<lime>Nᴇxᴛ ᴍᴏᴅᴜʟᴇs →</lime>",
                    List.of("<muted>Page <page> / <pages></muted>"), Map.of("page", page + 2, "pages", pages)));
        }
        show(player, holder);
        messages.sound(player, "menu-open", 0.5f, 1.2f);
    }

    @EventHandler(ignoreCancelled = true)
    public void onClick(final InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof Session session)) {
            return;
        }
        event.setCancelled(true);
        if (event.getWhoClicked() instanceof Player player) select(player, session, event.getRawSlot(), event.getClick());
    }

    private void show(Player player, Session session) {
        var slots = new java.util.HashSet<>(session.actions.keySet());
        slots.addAll(List.of(session.closeSlot, session.previous, session.next));
        MenuPresentation.open(messages, player, session.inventory, slots,
                (slot, click) -> select(player, session, slot, click));
    }

    private void select(Player player, Session session, int slot, org.bukkit.event.inventory.ClickType click) {
        if (slot < 0 || slot >= session.inventory.getSize()
                || (click != org.bukkit.event.inventory.ClickType.LEFT
                    && click != org.bukkit.event.inventory.ClickType.RIGHT)) return;
        final Module module = session.actions.get(slot);
        if (module != null || slot == session.closeSlot || slot == session.previous || slot == session.next) {
            MenuTransitions.nextTick(messages, scheduler, player, session.inventory, () -> {
                if (!player.hasPermission("essentialsdx.admin.admin") || !player.hasPermission("essentialsdx.command.essentialsdx")) {
                    MenuPresentation.close(messages, player);
                    messages.send(player, "error.no-permission");
                } else if (module == null) {
                    if (slot == session.previous) openPage(player, session.page - 1);
                    else if (slot == session.next) openPage(player, session.page + 1);
                    else if (session.confirmation) open(player); else MenuPresentation.close(messages, player);
                } else {
                    MenuPresentation.close(messages, player);
                    if (!session.confirmation) {
                        review(player, module);
                        return;
                    }
                    final java.util.UUID playerId = player.getUniqueId();
                    if (!saving.add(playerId)) {
                        messages.sendRaw(player, "<aqua>A configuration save is already running. Please wait.</aqua>");
                        return;
                    }
                    messages.sendRaw(player, configurations.file(FILE).getString("saving-message",
                            "<muted>Validating and backing up the reviewed change…</muted>"));
                    scheduler.runAsync(() -> {
                        try {
                            if (!MenuTransitions.authorized(scheduler, player, "essentialsdx.admin.admin",
                                    "essentialsdx.command.essentialsdx").join())
                                throw new IllegalStateException("Administrator disconnected or permission changed.");
                            configurations.saveReviewedChanges(List.of(new ConfigurationManager.Change(
                                    module.configurationFile(), "enabled", session.desired)), session.revision);
                            modules.reload();
                            scheduler.runEntity(player, () -> {
                                messages.sound(player, "success", 0.45f, 1.25f);
                                if (module == Module.MULTIREGION) messages.sendRaw(player,
                                        "<orange>Saved for restart.</orange> <muted>MultiRegion workers require the regional JAR and shared PostgreSQL. Review modules/multiregion/config.yml before restarting.</muted>");
                                else messages.sendRaw(player, "<lime><module></lime> <muted>is now</muted> <status><muted>.</muted>",
                                        Map.of("module", module.name(), "status", session.desired ? "enabled" : "disabled"));
                                open(player);
                            }, () -> { });
                        } catch (RuntimeException failure) {
                            scheduler.runEntity(player, () -> failure(player, module, failure), () -> { });
                        } finally { saving.remove(playerId); }
                    }, () -> saving.remove(playerId));
                }
            });
        }
    }

    private void review(final Player player, final Module module) {
        final Session session = new Session();
        session.confirmation = true;
        session.desired = !modules.enabled(module);
        session.revision = configurations.revision();
        session.closeSlot = 32;
        session.inventory = MenuPresentation.create(messages, session, 45, messages.menuLegacy(
                configurations.file(FILE).getString("review.title", "<aqua><bold>Rᴇᴠɪᴇᴡ Mᴏᴅᴜʟᴇ Cʜᴀɴɢᴇ</bold></aqua>"), Map.of()), "admin-detail");
        final ItemStack filler = item(Material.BLACK_STAINED_GLASS_PANE, " ", List.of(), Map.of());
        for (int slot = 0; configurations.file(FILE).getBoolean("fill-unused-slots", false) && slot < 45; slot++) session.inventory.setItem(slot, filler);
        session.inventory.setItem(13, item(Material.PAPER, "<aqua><module></aqua>",
                List.of("<muted>New enabled value: <value></muted>", "<muted>File: <file></muted>",
                        "<muted>A verified backup is created before saving.</muted>"),
                Map.of("module", module.name(), "value", session.desired, "file", module.configurationFile())));
        session.inventory.setItem(30, item(Material.LIME_CONCRETE, configurations.file(FILE).getString("review.apply-name",
                "<lime>Apply reviewed change</lime>"), List.of("<muted>Only this module's enabled switch changes.</muted>"), Map.of()));
        session.inventory.setItem(32, item(Material.RED_DYE, configurations.file(FILE).getString("review.cancel-name",
                "<red>Cancel without changes</red>"), List.of("<muted>Return to module control.</muted>"), Map.of()));
        session.actions.put(30, module);
        show(player, session);
    }

    private void failure(Player player, Module module, RuntimeException failure) {
        if (!player.isOnline() || !player.hasPermission("essentialsdx.admin.admin")
                || !player.hasPermission("essentialsdx.command.essentialsdx")) return;
        final String problem = java.util.Objects.toString(failure.getMessage(), failure.getClass().getSimpleName());
        messages.sendRaw(player, "<red>Module change was not applied.</red> <muted><file></muted>\n<orange><problem></orange>",
                Map.of("file", module.configurationFile(), "problem", problem));
        // An actionable error view, not a vanished menu or a falsely enabled card.
        final Session session = new Session(); session.confirmation = true; session.closeSlot = 31;
        session.inventory = MenuPresentation.create(messages, session, 45, messages.menuLegacy(
                configurations.file(FILE).getString("failure.title", "<red><bold>Cʜᴀɴɢᴇ ɴᴏᴛ ᴀᴘᴘʟɪᴇᴅ</bold></red>"), Map.of()), "admin-confirm");
        ItemStack filler = item(Material.BLACK_STAINED_GLASS_PANE, " ", List.of(), Map.of());
        for (int slot = 0; configurations.file(FILE).getBoolean("fill-unused-slots", false) && slot < 45; slot++) session.inventory.setItem(slot, filler);
        session.inventory.setItem(13, item(Material.RED_CONCRETE, "<red>Configuration needs attention</red>",
                List.of("<muted>Module: <module></muted>", "<muted>No new module state was published.</muted>", "", 
                        "<aqua>The exact file and problem are in chat.</aqua>",
                        "<muted>Fix invalid YAML before trying again.</muted>",
                        "<muted>For unapplied file edits: /edx reload preview</muted>",
                        "<muted>Review it, then use /edx reload confirm.</muted>",
                        "<muted>Restart-only settings still require a full restart.</muted>"), Map.of("module", module.name())));
        session.inventory.setItem(31, item(Material.ARROW, configurations.file(FILE).getString("failure.back-name",
                "<lime>Back to module control</lime>"), List.of(), Map.of()));
        show(player, session); messages.sound(player, "error", .45f, .8f);
    }

    @EventHandler(ignoreCancelled = true)
    public void onDrag(final InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof Session) {
            event.setCancelled(true);
        }
    }

    private ItemStack item(final Material material, final String name, final List<String> lore,
                           final Map<String, ?> values) {
        final ItemStack stack = new ItemStack(material);
        final ItemMeta meta = stack.getItemMeta();
        meta.setDisplayName(messages.menuLegacy(name, values));
        meta.setLore(lore.stream().map(line -> messages.menuLegacy(line, values)).toList());
        stack.setItemMeta(meta);
        return stack;
    }

    private Material material(final String path, final Material fallback) {
        final String configured = configurations.file(FILE).getString(path);
        final Material found = Material.matchMaterial(configured == null ? "" : configured);
        return found == null || !found.isItem() ? fallback : found;
    }

    private static final class Session implements InventoryHolder {
        private final Map<Integer, Module> actions = new java.util.HashMap<>();
        private Inventory inventory;
        private int closeSlot;
        private boolean confirmation;
        private boolean desired;
        private long revision;
        private int page;
        private int previous = -1;
        private int next = -1;

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }
}
