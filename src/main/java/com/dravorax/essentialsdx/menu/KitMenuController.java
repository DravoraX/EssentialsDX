package com.dravorax.essentialsdx.menu;

import com.dravorax.essentialsdx.command.CommandContext;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.kits.*;
import com.dravorax.essentialsdx.kits.storage.KitLedger;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.math.BigDecimal;
import java.util.*;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Predicate;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;

/** Copy-only menus: all native transfers are cancelled, including bottom-inventory shortcuts. */
public final class KitMenuController implements Listener {
    private final ConfigurationManager configs;
    private final KitCatalog catalog;
    private final KitActions service;
    private final MessageService messages;
    private final PlatformScheduler scheduler;
    private final BooleanSupplier available;
    private final boolean localEditor;
    private final Predicate<KitCatalog.Tier> upgradeSupported;
    private record Input(Player owner, Draft draft, Consumer<String> save) { }
    private final Map<UUID, Input> editorInputs = new java.util.concurrent.ConcurrentHashMap<>();

    public KitMenuController(ConfigurationManager configs, KitCatalog catalog, KitService service, MessageService messages, PlatformScheduler scheduler) {
        this(configs, catalog, service, messages, scheduler, () -> true, true, tier -> true);
    }

    public KitMenuController(ConfigurationManager configs, KitCatalog catalog, KitActions service, MessageService messages,
                             PlatformScheduler scheduler, BooleanSupplier available, boolean localEditor,
                             Predicate<KitCatalog.Tier> upgradeSupported) {
        this.configs = configs; this.catalog = catalog; this.service = service; this.messages = messages; this.scheduler = scheduler;
        this.available = available; this.localEditor = localEditor; this.upgradeSupported = upgradeSupported;
    }
    public boolean command(CommandContext context) {
        context.player().ifPresent(player -> editorInputs.remove(player.getUniqueId()));
        context.player().ifPresent(player -> {
            // Command aliases/namespaced labels are not authority. The plural command is a browser only.
            String label = context.label().toLowerCase(Locale.ROOT);
            label = label.substring(label.lastIndexOf(':') + 1);
            boolean browser = label.equals("kits");
            if (!available.getAsBoolean()) { service.tell(player, "regional-disabled"); return; }
            if (!catalog.commandEnabled(browser ? "kits" : "kit") || !base(player)) { service.tell(player, "no-permission"); return; }
            if (browser) { open(player); return; }
            String action = context.lowerArgument(0), id = context.lowerArgument(1);
            // The new subcommand must not make a previously valid kit named "create" unclaimable.
            if (action.equals("create") && id.isEmpty() && catalog.find(action).isPresent()) {
                claimNamed(player, action);
                return;
            }
            switch (action) {
                case "" -> open(player);
                case "claim" -> service.claim(player);
                case "review" -> {
                    if (!player.hasPermission("essentialsdx.kits.review")) { service.tell(player, "no-permission"); return; }
                    try { service.review(player, UUID.fromString(context.argument(1))); }
                    catch (IllegalArgumentException invalid) { service.tell(player, "usage"); }
                }
                case "create", "save", "edit" -> {
                    if (!localEditor) { service.tell(player, "regional-editor"); return; }
                    if (!admin(player) || !KitCatalog.validId(id)) { service.tell(player, "editor-usage"); return; }
                    int tier;
                    try { tier = context.argument(2).isEmpty() ? 1 : Integer.parseInt(context.argument(2)); }
                    catch (NumberFormatException invalid) { service.tell(player, "editor-usage"); return; }
                    long openedRevision = configs.revision();
                    var kit = catalog.find(id).orElse(null);
                    if (action.equals("create") && kit != null) { service.tell(player, "already-exists"); return; }
                    if (tier < 1 || tier > 5 || tier > (kit == null ? 1 : kit.tiers().size() + 1)) { service.tell(player, "editor-usage"); return; }
                    Draft draft = new Draft(kit == null ? openedRevision : kit.revision(), id, tier, kit);
                    try {
                        if (!action.equals("edit")) { draft.items.clear(); draft.items.putAll(KitItems.capture(player.getInventory())); saveReview(player, draft); }
                        else editor(player, draft);
                    } catch (RuntimeException invalid) { service.tell(player, "failed"); }
                }
                case "preview", "upgrade" -> service.snapshot(player, state -> {
                    var kit = catalog.find(id).orElse(null);
                    if (kit == null || !catalog.allowed(player, kit)) { service.tell(player, "no-permission"); return; }
                    if (action.equals("preview")) preview(player, kit, state);
                    else confirm(player, kit, state, true);
                });
                default -> claimNamed(player, action);
            }
        });
        return true;
    }
    private void claimNamed(Player player, String id) {
        service.snapshot(player, state -> {
            var kit = catalog.find(id).orElse(null);
            if (kit == null || !catalog.allowed(player, kit)) service.tell(player, "usage");
            else confirm(player, kit, state, false);
        });
    }
    public List<String> suggestions(CommandContext context) {
        if (!available.getAsBoolean() || !(context.sender() instanceof Player player) || !catalog.commandEnabled("kit")
                || !player.hasPermission("essentialsdx.command.kit")) return List.of();
        var suggestions = new ArrayList<String>();
        if (context.arguments().length <= 1) {
            suggestions.addAll(List.of("claim", "preview", "upgrade"));
            if (admin(player)) suggestions.addAll(List.of("create", "save", "edit"));
            if (player.hasPermission("essentialsdx.kits.review")) suggestions.add("review");
        }
        catalog.all().stream().filter(kit -> catalog.allowed(player, kit) || admin(player)).map(KitCatalog.Kit::id).forEach(suggestions::add);
        return suggestions;
    }
    private boolean admin(Player player) {
        return localEditor && catalog.commandEnabled("kit") && player.hasPermission("essentialsdx.command.kit") && player.hasPermission("essentialsdx.kits.edit");
    }
    public void open(Player player) {
        if (!catalog.commandEnabled("kits") || !base(player)) return;
        service.snapshot(player, state -> browse(player, state, 0));
    }
    private boolean base(Player player) {
        if (!player.isOnline() || !available.getAsBoolean()) return false;
        if (!catalog.enabled() || !player.hasPermission("essentialsdx.command.kit")) { service.tell(player, "no-permission"); return false; }
        return true;
    }
    private boolean reviewed(Player player, KitCatalog.Kit kit) {
        if (!base(player) || !catalog.commandEnabled("kit") || !catalog.allowed(player, kit)) { service.tell(player, "no-permission"); return false; }
        if (kit.revision() != configs.revision()) { service.tell(player, "changed"); return false; }
        return true;
    }
    private void browse(Player player, KitLedger.PlayerSnapshot state, int requested) {
        if (!base(player) || !catalog.commandEnabled("kits")) return;
        int size = Math.max(27, Math.min(54, configs.file(KitCatalog.MENU).getInt("size", 54)));
        size -= size % 9;
        var menu = page(configs.file(KitCatalog.MENU).getString("title"), Map.of(), size);
        menu.browser = true;
        List<KitCatalog.Kit> kits = catalog.all().stream().filter(KitCatalog.Kit::enabled)
                .filter(kit -> !configs.file(KitCatalog.MENU).getBoolean("hide-locked", false) || catalog.allowed(player, kit)).toList();
        var controls = MenuSlots.controls(configs.file(KitCatalog.MENU), size,
                Map.of("header", 4, "previous", 45, "close", 49, "vault", 51, "next", 53));
        final int contentEnd = size - 9;
        List<Integer> slots = configs.file(KitCatalog.MENU).getIntegerList("content-slots").stream()
                .filter(slot -> slot >= 9 && slot < contentEnd && !controls.containsValue(slot)).distinct().toList();
        if (slots.isEmpty()) slots = MenuSlots.centered(kits.size(), size).stream().filter(slot -> !controls.containsValue(slot)).toList();
        if (slots.isEmpty()) { service.tell(player, "failed"); return; }
        int pages = Math.max(1, (kits.size() + slots.size() - 1) / slots.size());
        int index = Math.max(0, Math.min(requested, pages - 1));
        boolean previewFirst = configs.file(KitCatalog.MENU).getString("primary-action", "PREVIEW").equalsIgnoreCase("PREVIEW");
        menu.inventory.setItem(controls.get("header"), MenuItems.configured(configs.file(KitCatalog.MENU), "header", Material.CHEST,
                "<body>Kɪᴛs</body>", List.of("<muted>Page <page>/<pages> · Choose your loadout</muted>"), messages, Map.of("page", index + 1, "pages", pages)));
        for (int offset = 0; offset < slots.size(); offset++) {
            int pos = index * slots.size() + offset;
            if (pos >= kits.size()) break;
            KitCatalog.Kit kit = kits.get(pos);
            int slot = slots.get(offset);
            if (!previewFirst && catalog.allowed(player, kit)) menu.secondary.put(slot, "Preview " + kit.id());
            String lore = !catalog.allowed(player, kit) && configs.file(KitCatalog.MENU).isList("locked-card-lore") ? "locked-card-lore" : "card-lore";
            icon(menu, slot, material(kit.icon(), Material.CHEST), kit.name(), configs.file(KitCatalog.MENU).getStringList(lore), values(player, kit, state));
            menu.actions.put(slot, p -> {
                if (!reviewed(p, kit)) return;
                if (menu.right || previewFirst)
                    preview(p, kit, state);
                else confirm(p, kit, state, false);
            });
        }
        if (kits.isEmpty()) icon(menu, slots.getFirst(), Material.BARRIER, label("empty-name"), List.of("<muted>Ask an owner to grant access or create a kit.</muted>"), Map.of());
        if (index > 0) menuButton(menu, controls.get("previous"), "previous", Material.ARROW, "<body>← Pʀᴇᴠɪᴏᴜs</body>", List.of(), Map.of(), p -> browse(p, state, index - 1));
        if (index + 1 < pages) menuButton(menu, controls.get("next"), "next", Material.ARROW, "<body>Nᴇxᴛ →</body>", List.of(), Map.of(), p -> browse(p, state, index + 1));
        menuButton(menu, controls.get("close"), "close", Material.BARRIER, label("close-name"), List.of(), Map.of(), viewer -> MenuPresentation.close(messages, viewer));
        if (player.hasPermission("essentialsdx.kits.claim") && (state.queuedItems() > 0 || state.reviewItems() > 0
                || configs.file(KitCatalog.MENU).getBoolean("show-empty-vault", false)))
            menuButton(menu, controls.get("vault"), "vault", Material.ENDER_CHEST, label("vault-name"),
                    List.of("<muted>Waiting stacks: <body><queued></body></muted>", "<muted>Held for review: <body><held></body></muted>", "<action>Collect what fits. Nothing drops.</action>"),
                    Map.of("queued", state.queuedItems(), "held", state.reviewItems()), p -> { MenuPresentation.close(messages, p); service.claim(p); });
        show(player, menu);
    }
    private Map<String, Object> values(Player player, KitCatalog.Kit kit, KitLedger.PlayerSnapshot state) {
        long remaining = Math.max(0, state.cooldowns().getOrDefault(kit.id(), 0L) - System.currentTimeMillis());
        return Map.of("kit", kit.id(), "tier", state.tiers().getOrDefault(kit.id(), 1), "max_tier", kit.tiers().size(),
                "price", kit.price().toPlainString(), "cooldown", remaining == 0 ? "Ready" : formatDuration((remaining + 999) / 1000),
                "access", catalog.allowed(player, kit) ? "Unlocked" : "Permission required");
    }
    private static String formatDuration(long seconds) { return (seconds / 3600) + "h " + ((seconds / 60) % 60) + "m " + (seconds % 60) + "s"; }
    private void preview(Player player, KitCatalog.Kit kit, KitLedger.PlayerSnapshot state) {
        preview(player, kit, state, state.tiers().getOrDefault(kit.id(), 1), false);
    }
    private void preview(Player player, KitCatalog.Kit kit, KitLedger.PlayerSnapshot state, int tier, boolean upgrading) {
        if (!reviewed(player, kit)) return;
        if (upgrading && !player.hasPermission("essentialsdx.kits.upgrade")) { service.tell(player, "no-permission"); return; }
        var menu = page(configs.file(KitCatalog.MENU).getString("preview-title"), Map.of("kit", kit.id()));
        try {
            for (int slot = 0; slot <= 40; slot++) menu.inventory.setItem(slot, null);
            for (var item : service.items(player, kit, tier)) menu.inventory.setItem(item.slot(), item.item());
        } catch (RuntimeException invalid) { service.tell(player, "failed"); return; }
        icon(menu, 43, Material.ARMOR_STAND, "<aqua>Eǫᴜɪᴘᴍᴇɴᴛ · Tier " + tier + "</aqua>", List.of("<muted>Bottom row: boots, legs, chest, head, offhand.</muted>", "<muted>Exact boosted items; preview cannot be taken.</muted>"), Map.of());
        menuButton(menu, 45, "back", Material.ARROW, label("back-name"), List.of(), Map.of(), p -> { if (upgrading) confirm(p, kit, state, true); else open(p); });
        menuButton(menu, 49, upgrading ? "upgrade" : "claim", Material.LIME_DYE, label(upgrading ? "upgrade-name" : "claim-name"),
                List.of("<body>Like these items?</body>", "<action>Click to review the price and claim.</action>"), Map.of(), p -> confirm(p, kit, state, upgrading));
        if (!upgrading && configs.file(KitCatalog.MENU).getBoolean("show-progression", false)
                && kit.tiers().containsKey(tier + 1) && upgradeSupported.test(kit.tiers().get(tier + 1))
                && player.hasPermission("essentialsdx.kits.upgrade"))
            button(menu, 53, Material.EXPERIENCE_BOTTLE, label("upgrade-name"), List.of("<muted>Review the next tier and its cost.</muted>"), p -> confirm(p, kit, state, true));
        show(player, menu);
    }
    private void confirm(Player player, KitCatalog.Kit kit, KitLedger.PlayerSnapshot state, boolean upgrade) {
        if (!reviewed(player, kit)) return;
        if (upgrade && !player.hasPermission("essentialsdx.kits.upgrade")) { service.tell(player, "no-permission"); return; }
        int tier = state.tiers().getOrDefault(kit.id(), 1);
        KitCatalog.Tier next = kit.tiers().get(tier + 1);
        if (upgrade && next == null) { service.tell(player, "maximum-tier"); return; }
        if (upgrade && !upgradeSupported.test(next)) { service.tell(player, "regional-xp"); return; }
        long revision = kit.revision();
        var menu = page(configs.file(KitCatalog.MENU).getString("confirm-title"), Map.of());
        icon(menu, 13, upgrade ? Material.EXPERIENCE_BOTTLE : material(kit.icon(), Material.CHEST), kit.name(),
                List.of("<muted>Action:</muted> <body>" + (upgrade ? "Upgrade to tier " + (tier + 1) : "Claim tier " + tier) + "</body>",
                        "<muted>Money:</muted> <orange>" + (upgrade ? next.upgradeMoney() : kit.price()).toPlainString() + "</orange>",
                        "<muted>XP levels:</muted> <lime>" + (upgrade ? next.upgradeLevels() : 0) + "</lime>",
                        "<muted>Available:</muted> <body><cooldown></body>", "", "<muted>Overflow stays private. No floor drops.</muted>",
                        upgrade ? "<muted>Upgrading does not reset your cooldown.</muted>" : ""), values(player, kit, state));
        // A dedicated preview has room for every slot, with the same rank boosts as delivery.
        button(menu, 31, Material.SPYGLASS, "<aqua>Vɪᴇᴡ Eᴠᴇʀʏ Iᴛᴇᴍ</aqua>",
                List.of("<muted>Exact item stats, equipment and rank boosts.</muted>"),
                p -> preview(p, kit, state, upgrade ? tier + 1 : tier, upgrade));
        menuButton(menu, 47, "back", Material.ARROW, label("back-name"), List.of(), Map.of(), p -> preview(p, kit, state));
        menuButton(menu, 51, "confirm", Material.LIME_DYE, label("confirm-name"), List.of("<muted>Rechecks access, price, tier and cooldown.</muted>"), Map.of(), p -> {
            MenuPresentation.close(messages, p); service.grant(p, kit.id(), upgrade, revision, tier);
        });
        menu.terminal.add(51);
        show(player, menu);
    }
    private void editor(Player player, Draft draft) {
        if (!admin(player)) { service.tell(player, "no-permission"); return; }
        var menu = page(configs.file(KitCatalog.EDITOR).getString("title"), Map.of("kit", draft.id + " · " + draft.tier), 54, "kits-editor");
        menu.editing = true;
        menu.draft = draft;
        for (int slot = 0; slot <= 40; slot++) menu.inventory.setItem(slot, draft.items.containsKey(slot) ? KitItems.decode(draft.items.get(slot)) : null);
        icon(menu, 43, Material.ARMOR_STAND, "<aqua>Cᴏᴘʏ Cᴀɴᴠᴀs</aqua>", List.of("<muted>0–35 inventory. Bottom five: boots,</muted>", "<muted>leggings, chestplate, helmet, offhand.</muted>", "<muted>Click your item, then a canvas slot.</muted>", "<muted>Right click canvas: erase a copy.</muted>", "<lime>Your originals are never consumed.</lime>"), Map.of());
        button(menu, 45, Material.RED_DYE, editorLabel("cancel-name"), List.of("<muted>Close without saving this draft.</muted>"), viewer -> MenuPresentation.close(messages, viewer));
        button(menu, 48, Material.COMPARATOR, editorLabel("settings-name"), List.of("<muted>Claim price, cooldown and access information.</muted>"), p -> settings(p, draft));
        button(menu, 50, Material.CHEST, editorLabel("capture-name"), List.of("<muted>Replace the draft with your whole loadout.</muted>"), p -> {
            Map<Integer, String> captured = KitItems.capture(p.getInventory());
            draft.items.clear(); draft.items.putAll(captured); editor(p, draft);
        });
        button(menu, 53, Material.LIME_CONCRETE, editorLabel("save-name"), List.of("<muted>Review, then save this tier.</muted>"), p -> saveReview(p, draft));
        show(player, menu);
    }
    private void settings(Player player, Draft draft) {
        if (!admin(player) || draft.revision != configs.revision()) return;
        var file = configs.file(KitCatalog.EDITOR);
        var menu = page(file.getString("settings-title", "<title>Kit settings</title>"), Map.of(), 54, "kits-settings");
        menu.editing = true;
        editValue(menu, draft, 10, "price", Material.GOLD_INGOT, "Claim price · " + draft.price.toPlainString(),
                "Price in coins (0 for free)", input -> draft.price = parseMoney(input));
        editValue(menu, draft, 12, "cooldown", Material.CLOCK, "Cooldown · " + formatDuration(draft.cooldown),
                "Cooldown in seconds", input -> draft.cooldown = whole(input, 31536000));
        editValue(menu, draft, 14, "limit", Material.BOOK, "Claims per player · " + (draft.claimLimit == 0 ? "Unlimited" : draft.claimLimit),
                "Maximum claims (0 for unlimited)", input -> draft.claimLimit = whole(input, 1000000));
        editValue(menu, draft, 16, "permission", Material.TRIPWIRE_HOOK, "Access permission",
                "Required permission", input -> {
                    if (!input.matches("[a-zA-Z0-9][a-zA-Z0-9_.-]{0,95}")) throw new IllegalArgumentException();
                    draft.permission = input;
                });
        Material icon = material(draft.icon, Material.CHEST);
        menu.secondary.put(19, "Use held item");
        editorButton(menu, 19, "icon", icon, "Kit icon", Map.of("value", icon.name()), actor -> {
            if (menu.right) {
                Material held = actor.getInventory().getItemInMainHand().getType();
                if (held.isAir() || !held.isItem()) { service.tell(actor, "editor-invalid"); return; }
                draft.icon = held.name();
                settings(actor, draft);
            } else prompt(actor, draft, "icon", "Minecraft item name", input -> {
                Material selected = Material.matchMaterial(input.replace(' ', '_'));
                if (selected == null || selected.isLegacy() || selected.isAir() || !selected.isItem()) throw new IllegalArgumentException();
                draft.icon = selected.name();
            });
        });
        editorButton(menu, 21, "enabled", draft.enabled ? Material.LIME_DYE : Material.GRAY_DYE,
                "Enabled · " + (draft.enabled ? "Yes" : "No"), Map.of("value", draft.enabled), actor -> {
                    draft.enabled = !draft.enabled;
                    settings(actor, draft);
                });
        editValue(menu, draft, 23, "label", Material.NAME_TAG, "Kit display name",
                "New display name", input -> {
                    if (input.isBlank() || input.length() > 48) throw new IllegalArgumentException();
                    draft.name = net.kyori.adventure.text.minimessage.MiniMessage.miniMessage().escapeTags(input);
                });
        if (file.getBoolean("show-progression", false)) {
            editValue(menu, draft, 29, "upgrade-money", Material.EMERALD, "Upgrade price · " + draft.upgradeMoney.toPlainString(),
                    "Upgrade price in coins", input -> {
                        draft.upgradeMoney = parseMoney(input);
                        if (draft.upgradeMoney.signum() > 0) draft.levels = 0;
                    });
            editValue(menu, draft, 33, "upgrade-levels", Material.EXPERIENCE_BOTTLE, "Upgrade levels · " + draft.levels,
                    "Required XP levels", input -> {
                        draft.levels = whole(input, 1000);
                        if (draft.levels > 0) draft.upgradeMoney = BigDecimal.ZERO;
                    });
        }
        button(menu, 49, Material.ARROW, label("back-name"), List.of(), actor -> editor(actor, draft));
        editorButton(menu, 53, "review-save", Material.LIME_CONCRETE, "Review save", Map.of(), actor -> saveReview(actor, draft));
        show(player, menu);
    }

    private void editorButton(Session menu, int slot, String key, Material icon, String label,
                              Map<String, ?> values, Consumer<Player> action) {
        menu.inventory.setItem(slot, MenuItems.configured(configs.file(KitCatalog.EDITOR), "setting-" + key,
                icon, "<body>" + label + "</body>", List.of("<muted>Saved with this kit draft.</muted>"), messages, values));
        menu.actions.put(slot, action);
    }

    private void editValue(Session menu, Draft draft, int slot, String key, Material icon,
                           String text, String field, Consumer<String> value) {
        editorButton(menu, slot, key, icon, text, Map.of("value", text),
                player -> prompt(player, draft, key, field, value));
    }

    private void prompt(Player player, Draft draft, String key, String field, Consumer<String> change) {
        var file = configs.file(KitCatalog.EDITOR);
        Consumer<String> complete = value -> {
            if (!admin(player) || draft.revision != configs.revision()) { service.tell(player, "changed"); return; }
            try {
                if (value.length() > 96 || value.codePoints().anyMatch(Character::isISOControl)) throw new IllegalArgumentException();
                change.accept(value.strip());
                settings(player, draft);
            } catch (IllegalArgumentException invalid) {
                service.tell(player, "editor-invalid");
                settings(player, draft);
            }
        };
        if (MenuPresentation.prompt(messages, player,
                messages.menuLegacy(file.getString("input-title", "<title>Edit kit setting</title>"), Map.of()),
                file.getString("setting-" + key + "-input", field), file.getString("input-submit", "Apply to draft"), 96, complete)) return;
        MenuPresentation.close(messages, player);
        UUID id = player.getUniqueId();
        var input = new Input(player, draft, complete);
        editorInputs.put(id, input);
        messages.sendRaw(player, file.getString("chat-input", "<body>Type <field> in chat, or type cancel.</body>"), Map.of("field", field));
        scheduler.runLaterEntity(player, () -> editorInputs.remove(id, input), () -> editorInputs.remove(id, input), 1200L);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void editorText(org.bukkit.event.player.AsyncPlayerChatEvent event) {
        Player owner = event.getPlayer();
        UUID id = owner.getUniqueId();
        Input input = editorInputs.get(id);
        if (input == null || input.owner != owner || !editorInputs.remove(id, input)) return;
        event.setCancelled(true);
        String text = event.getMessage();
        scheduler.runEntity(owner, () -> {
            if ("cancel".equalsIgnoreCase(text.strip())) settings(owner, input.draft);
            else input.save.accept(text);
        }, () -> { });
    }

    @EventHandler
    public void editorQuit(org.bukkit.event.player.PlayerQuitEvent event) {
        editorInputs.remove(event.getPlayer().getUniqueId());
    }

    static BigDecimal parseMoney(String value) {
        if (!value.matches("[0-9]{1,10}(?:\\.[0-9]{1,8})?")) throw new IllegalArgumentException();
        var amount = new BigDecimal(value);
        if (amount.compareTo(new BigDecimal("1000000000")) > 0) throw new IllegalArgumentException();
        return amount;
    }

    private static int whole(String value, int max) {
        if (!value.matches("[0-9]{1,8}")) throw new IllegalArgumentException();
        int number = Integer.parseInt(value);
        if (number > max) throw new IllegalArgumentException();
        return number;
    }

    private void saveReview(Player player, Draft draft) {
        if (!admin(player)) return;
        var menu = page(configs.file(KitCatalog.EDITOR).getString("review-title", "<title>Rᴇᴠɪᴇᴡ Kɪᴛ Sᴀᴠᴇ</title>"), Map.of(), 54, "kits-review");
        menu.editing = true;
        icon(menu, 13, Material.WRITABLE_BOOK, "<aqua><kit> · Tier <tier></aqua>",
                List.of("<muted>Captured stacks:</muted> <body><count></body>", "<muted>Claim money: " + draft.price + "</muted>",
                        "<muted>Cooldown: " + formatDuration(draft.cooldown) + "</muted>", "<muted>Permission: <permission></muted>",
                        "<muted>Enabled: " + draft.enabled + " · Icon: " + draft.icon + "</muted>",
                        "<muted>Claims per player: " + (draft.claimLimit == 0 ? "Unlimited" : draft.claimLimit) + "</muted>",
                        draft.fresh ? "<muted>Create a new kit; existing kits are protected.</muted>" : "<red>This replaces the reviewed tier's contents.</red>", "<muted>Changes elsewhere since opening cancel this save.</muted>"), Map.of("kit", draft.id, "tier", draft.tier, "count", draft.items.size(), "permission", draft.permission));
        button(menu, 47, Material.ORANGE_DYE, label("back-name"), List.of(), p -> editor(p, draft));
        editorButton(menu, 51, "confirm-save", Material.LIME_CONCRETE, "Save kit", Map.of(), p -> {
            if (!admin(p) || draft.items.isEmpty()) { service.tell(p, "changed"); return; }
            MenuPresentation.close(messages, p);
            List<ConfigurationManager.Change> edits = draft.changes();
            scheduler.runAsync(() -> {
                try {
                    if (!MenuTransitions.authorized(scheduler, p, "essentialsdx.command.kit", "essentialsdx.kits.edit").join() || !catalog.commandEnabled("kit"))
                        throw new IllegalStateException("Editor permission or module changed");
                    configs.saveReviewedChanges(edits, draft.revision);
                    scheduler.runEntity(p, () -> service.tell(p, "saved"), () -> { });
                } catch (RuntimeException failure) {
                    scheduler.runEntity(p, () -> service.tell(p, "save-failed", Map.of("problem", failure.getMessage())), () -> { });
                }
            });
        }); menu.terminal.add(51); show(player, menu);
    }
    private String label(String key) { return configs.file(KitCatalog.MENU).getString(key, key); }
    private String editorLabel(String key) { return configs.file(KitCatalog.EDITOR).getString(key, key); }
    private Session page(String title, Map<String, ?> values) {
        return page(title, values, 54);
    }
    private Session page(String title, Map<String, ?> values, int size) {
        return page(title, values, size, "kits");
    }
    private Session page(String title, Map<String, ?> values, int size, String id) {
        var session = new Session(); session.inventory = MenuPresentation.create(messages, session, size, messages.legacy(title, values), id);
        if (configs.file(KitCatalog.MENU).getBoolean("fill-unused-slots", false)) {
            ItemStack filler = item(material(configs.file(KitCatalog.MENU).getString("filler-material"), Material.BLACK_STAINED_GLASS_PANE), " ", List.of(), Map.of());
            for (int slot = 0; slot < size; slot++) session.inventory.setItem(slot, filler);
        }
        return session;
    }
    private void menuButton(Session session, int slot, String key, Material fallback, String name, List<String> lore,
                            Map<String, ?> values, Consumer<Player> action) {
        session.inventory.setItem(slot, MenuItems.configured(configs.file(KitCatalog.MENU), key, fallback, name, lore, messages, values));
        session.actions.put(slot, action);
    }
    private void show(Player player, Session session) {
        session.owner = player.getUniqueId();
        if (session.draft != null) MenuPresentation.openItemMenu(messages, player, session.inventory);
        else MenuPresentation.open(messages, player, session.inventory, session.actions.keySet(), session.secondary,
                (slot, click) -> select(player, session, slot, click));
        messages.sound(player, "menu-open", 0.35f, 1.15f);
    }
    private void button(Session session, int slot, Material material, String name, List<String> lore, Consumer<Player> action) { button(session, slot, material, name, lore, Map.of(), action); }
    private void button(Session session, int slot, Material material, String name, List<String> lore, Map<String, ?> values, Consumer<Player> action) {
        icon(session, slot, material, name, lore, values); session.actions.put(slot, action);
    }
    private void icon(Session session, int slot, Material material, String name, List<String> lore, Map<String, ?> values) { session.inventory.setItem(slot, item(material, name, lore, values)); }
    private ItemStack item(Material material, String name, List<String> lore, Map<String, ?> values) {
        var stack = new ItemStack(material); var meta = stack.getItemMeta();
        meta.setDisplayName(messages.menuLegacy(name, values)); meta.setLore(lore.stream().map(line -> messages.menuLegacy(line, values)).toList()); stack.setItemMeta(meta); return stack;
    }
    private static Material material(String name, Material fallback) {
        Material material = name == null ? null : Material.matchMaterial(name);
        return material == null || !material.isItem() || material.isAir() ? fallback : material;
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void click(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof Session menu)) return;
        boolean cancelled = event.isCancelled(); event.setCancelled(true);
        if (cancelled || !(event.getWhoClicked() instanceof Player player) || menu.pending || !authorized(player, menu)) return;
        int slot = event.getRawSlot();
        ClickType click = event.getClick();
        boolean ordinary = click == ClickType.LEFT || click == ClickType.RIGHT;
        if (menu.draft != null && (ordinary || click == ClickType.SHIFT_LEFT || click == ClickType.SHIFT_RIGHT)) {
            if (slot >= 54 && event.getClickedInventory() == player.getInventory() && !KitItems.empty(event.getCurrentItem())) {
                menu.draft.brush = event.getCurrentItem().clone();
                if (event.isShiftClick()) {
                    for (int target = 0; target < 36; target++) if (!menu.draft.items.containsKey(target)) { safeStamp(player, menu, target, menu.draft.brush); break; }
                } else service.tell(player, "brush");
                return;
            }
            if (slot >= 0 && slot <= 40) {
                if (event.isRightClick()) { menu.draft.items.remove(slot); menu.inventory.setItem(slot, null); }
                else {
                    ItemStack source = KitItems.empty(event.getCursor()) ? menu.draft.brush : event.getCursor();
                    if (!KitItems.empty(source)) safeStamp(player, menu, slot, source);
                }
                return;
            }
        }
        if (ordinary) select(player, menu, slot, click);
    }

    private void select(Player player, Session menu, int slot, ClickType click) {
        if (menu.pending || !authorized(player, menu)) return;
        Consumer<Player> action = menu.actions.get(slot);
        if (action != null) {
            menu.pending = true; menu.right = click.isRightClick();
            MenuTransitions.nextTick(messages, scheduler, player, menu.inventory, () -> {
                try { if (authorized(player, menu)) action.accept(player); }
                catch (RuntimeException invalid) { service.tell(player, "failed"); }
                finally { if (!menu.terminal.contains(slot)) menu.pending = false; }
            });
        }
    }
    private boolean authorized(Player player, Session menu) {
        if (!player.getUniqueId().equals(menu.owner)) return false;
        if (!base(player)) return false;
        if (menu.editing && !admin(player)) { service.tell(player, "no-permission"); return false; }
        if (!catalog.commandEnabled(menu.browser ? "kits" : "kit")) { service.tell(player, "no-permission"); return false; }
        return true;
    }
    private void safeStamp(Player player, Session menu, int slot, ItemStack source) {
        try { stamp(menu, slot, source); }
        catch (RuntimeException invalid) { service.tell(player, "failed"); }
    }
    private void stamp(Session menu, int slot, ItemStack source) {
        menu.draft.items.put(slot, KitItems.encode(source)); menu.inventory.setItem(slot, source.clone());
    }
    @EventHandler(priority = EventPriority.HIGHEST)
    public void drag(InventoryDragEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof Session menu)) return;
        boolean cancelled = event.isCancelled(); event.setCancelled(true);
        if (cancelled || menu.draft == null || menu.pending || !(event.getWhoClicked() instanceof Player player) || !authorized(player, menu)) return;
        // Copy the drag's proposed amounts; never move or remove the real cursor stack.
        // Stage all encodings first so an invalid oversized item cannot leave a partial draft.
        try {
            var captured = new TreeMap<Integer, String>();
            for (var entry : event.getNewItems().entrySet()) if (entry.getKey() >= 0 && entry.getKey() <= 40)
                captured.put(entry.getKey(), KitItems.encode(entry.getValue()));
            captured.forEach((slot, data) -> { menu.draft.items.put(slot, data); menu.inventory.setItem(slot, event.getNewItems().get(slot).clone()); });
        } catch (RuntimeException invalid) { service.tell(player, "failed"); }
    }
    private static final class Session implements InventoryHolder {
        UUID owner;
        Inventory inventory; final Map<Integer, Consumer<Player>> actions = new HashMap<>();
        final Map<Integer, String> secondary = new HashMap<>();
        final Set<Integer> terminal = new HashSet<>(); Draft draft; boolean pending, right, editing, browser;
        @Override public Inventory getInventory() { return inventory; }
    }
    private static final class Draft {
        final long revision; final String id; final int tier; final boolean fresh; String permission, name, icon; boolean enabled;
        final Map<Integer, String> items = new TreeMap<>(); ItemStack brush;
        BigDecimal price, upgradeMoney; long cooldown; int levels, claimLimit;
        Draft(long revision, String id, int tier, KitCatalog.Kit kit) {
            this.revision = revision; this.id = id; this.tier = tier; fresh = kit == null;
            name = kit == null ? id : kit.name();
            icon = kit == null ? "CHEST" : kit.icon();
            enabled = kit == null || kit.enabled();
            claimLimit = kit == null ? 0 : kit.claimLimit();
            permission = kit == null ? "essentialsdx.kits." + id : kit.permission();
            price = kit == null ? BigDecimal.ZERO : kit.price(); cooldown = kit == null ? 86400 : kit.cooldownSeconds();
            var content = kit == null ? null : kit.tiers().get(tier);
            upgradeMoney = content == null ? BigDecimal.ZERO : content.upgradeMoney(); levels = content == null ? 0 : content.upgradeLevels();
            if (content != null) items.putAll(content.items());
        }
        List<ConfigurationManager.Change> changes() {
            String base = "kits." + id + ".";
            var edits = new ArrayList<ConfigurationManager.Change>();
            edits.add(change(base + "enabled", enabled));
            edits.add(change(base + "name", name));
            edits.add(change(base + "icon", icon == null ? "CHEST" : icon));
            edits.add(change(base + "permission", permission));
            edits.add(change(base + "claim-limit", claimLimit));
            edits.add(change(base + "claim-money", price.toPlainString())); edits.add(change(base + "cooldown-seconds", cooldown));
            String tierBase = base + "tiers." + tier + ".";
            edits.add(change(tierBase + "upgrade-money", upgradeMoney.toPlainString())); edits.add(change(tierBase + "upgrade-levels", levels));
            var serialized = new TreeMap<String, String>(); items.forEach((slot, data) -> serialized.put(slot.toString(), data));
            edits.add(change(tierBase + "items", serialized)); return List.copyOf(edits);
        }
        private ConfigurationManager.Change change(String key, Object value) { return new ConfigurationManager.Change(KitCatalog.DEFINITIONS, key, value); }
    }
}
