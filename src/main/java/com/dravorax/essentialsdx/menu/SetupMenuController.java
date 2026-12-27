package com.dravorax.essentialsdx.menu;

import com.dravorax.essentialsdx.api.model.StoredLocation;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.module.ModuleManager;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import com.dravorax.essentialsdx.region.RegionProviderRegistry;
import com.dravorax.essentialsdx.setup.PermissionTemplates;
import com.dravorax.essentialsdx.storage.LocationRepository;
import java.util.*;
import java.util.function.Consumer;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;

/** Per-inventory drafts: no repeating tasks, no global player/session cache, no silent writes. */
public final class SetupMenuController implements Listener {
    private static final String FILE = "modules/core/setup.yml";
    private static final List<Integer> CONTENT = List.of(10,11,12,13,14,15,16,19,20,21,22,23,24,25,28,29,30,31,32,33,34,37,38,43);
    private static final List<Integer> MODULE_SLOTS = List.of(10, 12, 14, 16, 28, 30, 32, 34);
    private final ConfigurationManager configs;
    private final ModuleManager modules;
    private final PlatformScheduler scheduler;
    private final MessageService messages;
    private final LocationRepository locations;
    private final RegionProviderRegistry regions;

    public SetupMenuController(ConfigurationManager configs, ModuleManager modules, PlatformScheduler scheduler,
                               MessageService messages, LocationRepository locations, RegionProviderRegistry regions) {
        this.configs = configs; this.modules = modules; this.scheduler = scheduler;
        this.messages = messages; this.locations = locations; this.regions = regions;
    }

    public void open(Player owner) {
        if (!allowed(owner)) return;
        var oldSpawn = locations.spawn().orElse(null);
        var oldFirstSpawn = locations.firstSpawn().orElse(null);
        var source = MenuPresentation.currentInventory(messages, owner);
        messages.sendRaw(owner, "<muted>Validating configuration for your setup draft…</muted>");
        scheduler.runAsync(() -> {
            try {
                var baseline = configs.prepareReview();
                scheduler.runEntity(owner, () -> {
                    if (!allowed(owner) || MenuPresentation.currentInventory(messages, owner) != source) return;
                    if (baseline.revision() != configs.revision()) {
                        messages.sendRaw(owner, "<red>Configuration changed while opening. Reopen /edx setup.</red>");
                        return;
                    }
                    home(owner, new Draft(baseline, oldSpawn, oldFirstSpawn));
                }, () -> { });
            } catch (RuntimeException failure) {
                scheduler.runEntity(owner, () -> messages.sendRaw(owner, "<red>Cannot open setup: <problem></red>",
                        Map.of("problem", String.valueOf(failure.getMessage()))), () -> { });
            }
        });
    }

    private void home(Player owner, Draft draft) {
        var page = page(draft, "Oᴡɴᴇʀ Sᴇᴛᴜᴘ");
        configured(page, 10, "spawn", Material.RED_BED, p -> spawn(p, draft));
        configured(page, 12, "rtp", Material.COMPASS, p -> rtpProfiles(p, draft, 0));
        configured(page, 14, "economy", Material.GOLD_INGOT, p -> economy(p, draft));
        configured(page, 16, "modules", Material.BEACON, p -> modules(p, draft));
        configured(page, 20, "appearance", Material.LIME_DYE, p -> appearance(p, draft));
        configured(page, 24, "templates", Material.WRITABLE_BOOK, p -> templates(p, draft));
        configured(page, 40, "review", Material.EMERALD, p -> review(p, draft, 0));
        show(owner, page);
    }

    private void spawn(Player owner, Draft draft) {
        var page = page(draft, "Sᴘᴀᴡɴ · 1/5");
        button(page, 20, Material.RED_BED, "<green>Set regular spawn here</green>",
                List.of("<muted>Captures your position when clicked.</muted>", "<muted>Applies only after final review.</muted>"), p -> {
                    draft.spawn = StoredLocation.from(p.getLocation(), regions.active().currentRegion(p), null);
                    spawn(p, draft);
                });
        button(page, 24, Material.LIME_BED, "<lime>Set first-join spawn here</lime>",
                List.of("<muted>New players use this on their first join.</muted>"), p -> {
                    draft.firstSpawn = StoredLocation.from(p.getLocation(), regions.active().currentRegion(p), null);
                    draft.set("modules/spawn/config.yml", "first-join.enabled", true);
                    spawn(p, draft);
                });
        button(page, 31, Material.OAK_DOOR, "<aqua>Returning players: <value></aqua>",
                List.of("<muted>Click to cycle KEEP_LOCATION, SPAWN, FIRST_SPAWN.</muted>"),
                Map.of("value", draft.value(configs, "modules/spawn/config.yml", "returning-players.mode")), p -> {
                    String current = String.valueOf(draft.value(configs, "modules/spawn/config.yml", "returning-players.mode"));
                    String next = switch (current) { case "KEEP_LOCATION" -> "SPAWN"; case "SPAWN" -> "FIRST_SPAWN"; default -> "KEEP_LOCATION"; };
                    draft.set("modules/spawn/config.yml", "returning-players.mode", next);
                    spawn(p, draft);
                });
        back(page); show(owner, page);
    }

    private void rtpProfiles(Player owner, Draft draft, int requested) {
        var section = draft.baseline.file("modules/rtp/worlds.yml").getConfigurationSection("destinations");
        var profiles = section == null ? List.<String>of() : section.getKeys(false).stream().sorted().toList();
        var page = page(draft, "RTP · Cʜᴏᴏsᴇ Pʀᴏғɪʟᴇ");
        int index = boundedPage(requested, profiles.size());
        for (int i = index * CONTENT.size(); i < Math.min(profiles.size(), (index + 1) * CONTENT.size()); i++) {
            String profile = profiles.get(i);
            button(page, CONTENT.get(i % CONTENT.size()), Material.ENDER_PEARL, "<lime><profile></lime>",
                    List.of("<muted>Select which world this menu entry uses.</muted>"), Map.of("profile", profile),
                    p -> worlds(p, draft, profile, 0));
        }
        pagination(page, index, profiles.size(), p -> rtpProfiles(p, draft, index - 1), p -> rtpProfiles(p, draft, index + 1));
        back(page); show(owner, page);
    }

    private void worlds(Player owner, Draft draft, String profile, int requested) {
        var worlds = Bukkit.getWorlds().stream().sorted(Comparator.comparing(World::getName)).toList();
        int index = boundedPage(requested, worlds.size());
        var page = page(draft, "RTP · Lᴏᴀᴅᴇᴅ Wᴏʀʟᴅs");
        for (int i = index * CONTENT.size(); i < Math.min(worlds.size(), (index + 1) * CONTENT.size()); i++) {
            World world = worlds.get(i);
            final String name = world.getName();
            final int minY = world.getMinHeight() + 1;
            final int maxY = world.getEnvironment() == World.Environment.NETHER
                    ? Math.min(120, world.getMaxHeight() - 1) : world.getMaxHeight() - 1;
            button(page, CONTENT.get(i % CONTENT.size()), Material.GRASS_BLOCK, "<green><world></green>",
                    List.of("<muted>Profile: <profile></muted>", "<muted>Vertical range: <minimum> to <maximum></muted>",
                            "<orange>Radius and menu slot stay unchanged.</orange>"),
                    Map.of("world", name, "profile", profile, "minimum", minY, "maximum", maxY), p -> {
                        String path = "destinations." + profile + ".";
                        draft.set("modules/rtp/worlds.yml", path + "world", name);
                        draft.set("modules/rtp/worlds.yml", path + "enabled", true);
                        draft.set("modules/rtp/worlds.yml", path + "minimum-y", minY);
                        draft.set("modules/rtp/worlds.yml", path + "maximum-y", maxY);
                        rtpProfiles(p, draft, 0);
                    });
        }
        pagination(page, index, worlds.size(), p -> worlds(p, draft, profile, index - 1), p -> worlds(p, draft, profile, index + 1));
        back(page); show(owner, page);
    }

    private void economy(Player owner, Draft draft) {
        var page = page(draft, "Eᴄᴏɴᴏᴍʏ · 3/5");
        button(page, 20, Material.GOLD_INGOT, "<lime>Built-in economy</lime>",
                List.of("<muted>EssentialsDX owns the balances.</muted>", "<red>Requires restart.</red>"), p -> {
                    draft.set("modules/economy/config.yml", "mode", "BUILTIN"); home(p, draft);
                });
        button(page, 24, Material.CHEST, "<aqua>Automatic / external Vault</aqua>",
                List.of("<muted>Prefer the installed Vault economy.</muted>", "<muted>Fall back to built-in when none exists.</muted>",
                        "<red>Requires restart. Balances are NOT moved between providers.</red>"), p -> {
                    draft.set("modules/economy/config.yml", "mode", "AUTO"); home(p, draft);
                });
        back(page); show(owner, page);
    }

    private void modules(Player owner, Draft draft) {
        modules(owner, draft, 0);
    }

    static List<ModuleManager.Module> modulePage(int requested) {
        final var all = List.of(ModuleManager.Module.values());
        final int index = Math.max(0, Math.min(requested, (all.size() - 1) / MODULE_SLOTS.size()));
        return all.subList(index * MODULE_SLOTS.size(), Math.min(all.size(), (index + 1) * MODULE_SLOTS.size()));
    }

    private void modules(Player owner, Draft draft, int requested) {
        final int pages = (ModuleManager.Module.values().length + MODULE_SLOTS.size() - 1) / MODULE_SLOTS.size();
        final int index = Math.max(0, Math.min(requested, pages - 1));
        var page = page(draft, "Mᴏᴅᴜʟᴇs · " + (index + 1) + "/" + pages);
        int i = 0;
        for (var module : modulePage(index)) {
            boolean enabled = Boolean.TRUE.equals(draft.value(configs, module.configurationFile(), "enabled"));
            boolean live = configs.file(module.configurationFile()).getBoolean("enabled", true);
            button(page, MODULE_SLOTS.get(i++), enabled ? Material.LIME_DYE : Material.RED_DYE,
                    enabled ? "<lime><module> · selected ON</lime>" : "<red><module> · selected OFF</red>",
                    List.of("<body>Active now: <live></body>", "<body>Selected: <selected></body>", "",
                            "<muted>Click to change your selection.</muted>", module==ModuleManager.Module.MULTIREGION
                                    ? "<orange>Review & Save prepares a FULL RESTART.</orange>" : "<lime>Click Review & Save below to activate it.</lime>",
                            module==ModuleManager.Module.MULTIREGION ? "<muted>Regional JAR + shared PostgreSQL required.</muted>" : "<muted>Player permissions and disabled commands stay unchanged.</muted>"),
                    Map.of("module", com.dravorax.essentialsdx.messaging.SmallCaps.text(module.name().replace('_', ' ')),
                            "live", live ? "ON" : "OFF", "selected", enabled ? "ON" : "OFF"), p -> {
                        if(!enabled&&module==ModuleManager.Module.DISCORD
                                &&draft.baseline.file("modules/discord/config.yml").getString("webhook-url","").isBlank()) {
                            messages.sendRaw(p,"<orange>Discord needs a webhook first.</orange> <body>Set webhook-url in modules/discord/config.yml, then reopen setup. Other modules can still be saved.</body>");
                            modules(p,draft,index);return;
                        }
                        draft.set(module.configurationFile(), "enabled", !enabled);
                        messages.sendRaw(p,"<aqua>Selection changed.</aqua> <lime>Click Review & Save, then Apply.</lime>");
                        modules(p, draft, index);
                    });
        }
        if (index > 0) configured(page, 45, "previous", Material.ORANGE_DYE, p -> modules(p, draft, index - 1));
        if (index + 1 < pages) configured(page, 53, "next", Material.LIME_DYE, p -> modules(p, draft, index + 1));
        back(page); show(owner, page);
    }

    private void appearance(Player owner, Draft draft) {
        var page = page(draft, "Aᴘᴘᴇᴀʀᴀɴᴄᴇ · 5/5");
        for (String setting : List.of("typography.small-caps", "sounds.enabled")) {
            boolean enabled = Boolean.TRUE.equals(draft.value(configs, "appearance.yml", setting));
            button(page, setting.startsWith("typography") ? 20 : 24, enabled ? Material.LIME_DYE : Material.RED_DYE,
                    "<aqua><setting>: <value></aqua>", List.of("<muted>Click to toggle.</muted>"),
                    Map.of("setting", setting, "value", enabled), p -> {
                        draft.set("appearance.yml", setting, !enabled); appearance(p, draft);
                    });
        }
        button(page, 31, Material.LIGHT_BLUE_DYE, "<aqua><bold>Lime + Aqua menu preset</bold></aqua>",
                List.of("<body>Refresh menu text, icons, layout and colours.</body>",
                        "<muted>Replaces custom menu artwork and labels.</muted>",
                        "<muted>Keeps worlds, permissions, kit items and prices.</muted>", "", "<lime>Click to add to your draft. Review before saving.</lime>"), p -> {
                    configs.visualPresetChanges(draft.baseline).forEach(change -> draft.set(change.file(), change.path(), change.value()));
                    review(p, draft, 0);
                });
        back(page); show(owner, page);
    }

    private void review(Player owner, Draft draft, int requested) {
        var values = new ArrayList<Map.Entry<String, Object>>();
        // Show paths, never secret values from external YAML edits. The owner explicitly
        // reviews that these already-on-disk changes join the wizard's final transaction.
        for (String path : draft.baseline.changes()) {
            values.add(Map.entry(path, draft.baseline.restartRequired().contains(path)
                    ? "Existing file edit · applies after restart" : "Existing file edit · applies with this draft"));
        }
        draft.edits.values().forEach(change -> values.add(Map.entry(change.file() + ":" + change.path(), change.value())));
        if (draft.spawn != null) values.add(Map.entry("Regular spawn", describe(draft.spawn)));
        if (draft.firstSpawn != null) values.add(Map.entry("First-join spawn", describe(draft.firstSpawn)));
        var page = page(draft, "Rᴇᴠɪᴇᴡ · Nᴏᴛ Sᴀᴠᴇᴅ Yᴇᴛ");
        int index = boundedPage(requested, values.size());
        for (int i = index * CONTENT.size(); i < Math.min(values.size(), (index + 1) * CONTENT.size()); i++) {
            var entry = values.get(i);
            button(page, CONTENT.get(i % CONTENT.size()), Material.PAPER, "<aqua><setting></aqua>",
                    List.of("<body><value></body>"), Map.of("setting", entry.getKey(), "value", entry.getValue()), null);
        }
        configured(page, 40, "apply", Material.LIME_CONCRETE, p -> apply(p, draft));
        pagination(page, index, values.size(), p -> review(p, draft, index - 1), p -> review(p, draft, index + 1));
        back(page); show(owner, page);
    }

    private void apply(Player owner, Draft draft) {
        if (!allowed(owner) || draft.applied) return;
        if (draft.revision != configs.revision() || !Objects.equals(draft.oldSpawn, locations.spawn().orElse(null))
                || !Objects.equals(draft.oldFirstSpawn, locations.firstSpawn().orElse(null))) {
            messages.sendRaw(owner, "<red>Settings changed while this draft was open. Reopen /edx setup and review again.</red>");
            return;
        }
        messages.sendRaw(owner, "<aqua>Saving reviewed settings and creating backups…</aqua>");
        final Inventory source = MenuPresentation.currentInventory(messages, owner);
        draft.applied = true;
        var edits = List.copyOf(draft.edits.values());
        scheduler.runAsync(() -> {
            try {
                if (!MenuTransitions.authorized(scheduler, owner, "essentialsdx.admin.setup",
                        "essentialsdx.command.essentialsdx").join())
                    throw new IllegalStateException("Owner disconnected or setup permission changed.");
                configs.saveReviewedSetup(edits, draft.baseline, locations,
                        draft.spawn, draft.firstSpawn, draft.oldSpawn, draft.oldFirstSpawn);
                modules.reload();
                scheduler.runEntity(owner, () -> {
                    messages.sendRaw(owner, "<lime>Reviewed settings saved. No player permissions were assigned.</lime>");
                    for (String key : configs.restartRequired()) messages.sendRaw(owner,
                            "<orange>Requires full restart: <setting></orange>", Map.of("setting", key));
                    messages.sound(owner, "success", 0.6f, 1.2f);
                    if (allowed(owner) && MenuPresentation.currentInventory(messages, owner) == source) result(owner, draft, null);
                }, () -> { });
            } catch (RuntimeException failure) {
                scheduler.runEntity(owner, () -> {
                    if (!allowed(owner)) return;
                    messages.sendRaw(owner, "<red><problem></red>", Map.of("problem", "Setup was not confirmed: " + failure.getMessage()));
                    if (MenuPresentation.currentInventory(messages, owner) == source) result(owner, draft, failure.getMessage());
                }, () -> { });
            }
        });
    }

    private void result(Player owner, Draft draft, String problem) {
        var page = new Page(draft); page.result = true;
        page.inventory = MenuPresentation.create(messages, page,54,messages.menuLegacy(problem==null
                ? "<title>Sᴇᴛᴜᴘ Sᴀᴠᴇᴅ</title>" : "<title>Sᴇᴛᴜᴘ Nᴏᴛ Cᴏɴғɪʀᴍᴇᴅ</title>",Map.of()), "setup-result");
        button(page,22,problem==null?Material.LIME_CONCRETE:Material.RED_CONCRETE,
                problem==null?"<lime>Sᴀғᴇ Sᴇᴛᴛɪɴɢs Aʀᴇ Aᴄᴛɪᴠᴇ</lime>":"<red>Cʜᴀɴɢᴇ Nᴏᴛ Cᴏɴғɪʀᴍᴇᴅ</red>",
                problem==null?List.of("<body>Your module selections were saved.</body>","<muted>Permissions are still required to use commands.</muted>",
                        "<orange>Startup-only settings wait for restart.</orange>")
                        :List.of("<body><problem></body>","<muted>Reopen to review current settings before retrying.</muted>"),Map.of("problem",String.valueOf(problem)),null);
        button(page,40,Material.LIGHT_BLUE_CONCRETE,"<aqua>Oᴘᴇɴ Fʀᴇsʜ Sᴇᴛᴜᴘ</aqua>",List.of(),this::open);
        configured(page,49,"cancel",Material.RED_CONCRETE,p->{});show(owner,page);
    }

    private void templates(Player owner, Draft draft) {
        var page = page(draft, "Rᴏʟᴇ Tᴇᴍᴘʟᴀᴛᴇs");
        var section = draft.baseline.file(FILE).getConfigurationSection("permission-templates");
        if (section != null) {
            int index = 0;
            for (String key : section.getKeys(false)) {
                if (index >= CONTENT.size()) break;
                String group = section.getString(key + ".group", "");
                var nodes = List.copyOf(section.getStringList(key + ".nodes"));
                button(page, CONTENT.get(index++), Material.WRITABLE_BOOK, "<aqua><group></aqua>",
                        List.of("<muted>Review <count> exact nodes before creating.</muted>", "<muted>Existing groups will not be changed.</muted>"),
                        Map.of("group", group, "count", nodes.size()), p -> templateReview(p, draft, group, nodes, 0));
            }
        }
        back(page); show(owner, page);
    }

    private void templateReview(Player owner, Draft draft, String group, List<String> nodes, int requested) {
        var page = page(draft, "Rᴇᴠɪᴇᴡ Nᴇᴡ Rᴏʟᴇ");
        int index = boundedPage(requested, nodes.size());
        for (int i = index * CONTENT.size(); i < Math.min(nodes.size(), (index + 1) * CONTENT.size()); i++)
            button(page, CONTENT.get(i % CONTENT.size()), Material.PAPER, "<body><permission></body>",
                    List.of("<muted>Group: <group></muted>", "<lime>Grant: true</lime>"),
                    Map.of("permission", nodes.get(i), "group", group), null);
        if ((index + 1) * CONTENT.size() >= nodes.size()) {
            button(page, 40, Material.EMERALD_BLOCK, "<lime>Create reviewed group: <group></lime>",
                    List.of("<muted>Assigns no players. Adds no inheritance.</muted>", "<aqua>Separate from the settings draft.</aqua>"),
                    Map.of("group", group), p -> {
                        if (configs.revision() != draft.revision) {
                            messages.sendRaw(p, "<red>Configuration changed. Reopen /edx setup before applying a role.</red>"); return;
                        }
                        if (!Bukkit.getPluginManager().isPluginEnabled("LuckPerms")) {
                            messages.sendRaw(p, "<red>LuckPerms is required to create role templates.</red>"); return;
                        }
                        try {
                            PermissionTemplates.create(group, nodes, () -> MenuTransitions.authorized(
                                    scheduler, p, "essentialsdx.admin.setup", "essentialsdx.command.essentialsdx"))
                                    .whenComplete((ignored, failure) ->
                                    scheduler.runEntity(p, () -> messages.sendRaw(p, failure == null
                                            ? "<lime>Created <group>. No players were assigned.</lime>"
                                            : "<red>Role creation failed: <problem></red>",
                                            Map.of("group", group, "problem", failure == null ? "" : failure.getMessage())),
                                            () -> { }));
                        } catch (IllegalArgumentException failure) {
                            messages.sendRaw(p, "<red><problem></red>", Map.of("problem", failure.getMessage()));
                        }
                    });
        }
        pagination(page, index, nodes.size(), p -> templateReview(p, draft, group, nodes, index - 1),
                p -> templateReview(p, draft, group, nodes, index + 1));
        back(page); show(owner, page);
    }

    private Page page(Draft draft, String section) {
        var page = new Page(draft);
        page.inventory = MenuPresentation.create(messages, page, 54, messages.menuLegacy(configs.file(FILE).getString("title", section), Map.of()), "setup");
        if (configs.file(FILE).getBoolean("fill-unused-slots", false)) {
            var filler = item(Material.BLACK_STAINED_GLASS_PANE, " ", List.of(), Map.of());
            for (int i = 0; i < 54; i++) page.inventory.setItem(i, filler);
        }
        page.inventory.setItem(4, item(Material.NETHER_STAR, configs.file(FILE).getString("header",
                "<aqua><bold><section></bold></aqua>"),
                configs.file(FILE).getStringList("header-lore"), Map.of("section", section, "count", draft.edits.size()
                        + draft.baseline.changes().size() + (draft.spawn == null ? 0 : 1) + (draft.firstSpawn == null ? 0 : 1))));
        configured(page, 40, "review", Material.LIME_CONCRETE, p -> review(p, draft, 0));
        configured(page, 49, "cancel", Material.RED_CONCRETE, p -> { });
        return page;
    }
    private void back(Page page) { configured(page, 48, "back", Material.ORANGE_DYE, p -> home(p, page.draft)); }
    private void configured(Page page, int slot, String key, Material material, Consumer<Player> action) {
        button(page, slot, material, configs.file(FILE).getString(key + "-name", key),
                configs.file(FILE).getStringList(key + "-lore"), action);
    }
    private void button(Page page, int slot, Material material, String title, List<String> lore, Consumer<Player> action) {
        button(page, slot, material, title, lore, Map.of(), action);
    }
    private void button(Page page, int slot, Material material, String title, List<String> lore, Map<String, ?> values, Consumer<Player> action) {
        page.inventory.setItem(slot, item(material, title, lore, values));
        if (action != null) page.actions.put(slot, action);
    }
    private ItemStack item(Material material, String title, List<String> lore, Map<String, ?> values) {
        var item = new ItemStack(material); var meta = item.getItemMeta();
        meta.setDisplayName(messages.menuLegacy(title, values));
        meta.setLore(lore.stream().map(line -> messages.menuLegacy(line, values)).toList());
        item.setItemMeta(meta); return item;
    }
    private void pagination(Page page, int index, int count, Consumer<Player> previous, Consumer<Player> next) {
        if (index > 0) button(page, 45, Material.ARROW, "<aqua>Previous page</aqua>", List.of(), previous);
        if ((index + 1) * CONTENT.size() < count) button(page, 53, Material.ARROW, "<lime>Next page</lime>", List.of(), next);
    }
    private static int boundedPage(int requested, int count) {
        return Math.max(0, Math.min(requested, Math.max(0, (count - 1) / CONTENT.size())));
    }
    private static String describe(StoredLocation location) {
        return location.world() + " @ " + Math.round(location.x()) + ", " + Math.round(location.y()) + ", " + Math.round(location.z());
    }
    private boolean allowed(Player player) {
        boolean allowed = player.isOnline() && player.hasPermission("essentialsdx.command.essentialsdx") && player.hasPermission("essentialsdx.admin.setup");
        if (!allowed) messages.send(player, "error.no-permission");
        return allowed;
    }
    private void show(Player player, Page page) {
        page.owner = player.getUniqueId();
        MenuPresentation.open(messages, player, page.inventory, page.actions.keySet(), (slot, click) -> select(player, page, slot, click));
        messages.sound(player, "menu-open", 0.35f, 1.2f);
    }
    @EventHandler(priority = org.bukkit.event.EventPriority.HIGHEST) public void click(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof Page page)) return;
        boolean cancelled = event.isCancelled();
        event.setCancelled(true);
        if (!cancelled && event.getWhoClicked() instanceof Player player)
            select(player, page, event.getRawSlot(), event.getClick());
    }
    private void select(Player player, Page page, int slot, org.bukkit.event.inventory.ClickType click) {
        if (page.pending || page.draft.applied && !page.result || !player.getUniqueId().equals(page.owner)
                || click != org.bukkit.event.inventory.ClickType.LEFT || slot < 0 || slot >= 54) return;
        var action = page.actions.get(slot);
        if (action == null) return;
        page.pending = true;
        MenuTransitions.nextTick(messages, scheduler, player, page.inventory, () -> {
            MenuPresentation.close(messages, player);
            if (allowed(player)) action.accept(player);
        });
    }
    @EventHandler(priority = org.bukkit.event.EventPriority.HIGHEST) public void drag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof Page) event.setCancelled(true);
    }
    private static final class Draft {
        final long revision;
        final ConfigurationManager.ReviewedState baseline;
        boolean applied;
        final StoredLocation oldSpawn, oldFirstSpawn;
        final Map<String, ConfigurationManager.Change> edits = new LinkedHashMap<>();
        StoredLocation spawn, firstSpawn;
        Draft(ConfigurationManager.ReviewedState baseline, StoredLocation oldSpawn, StoredLocation oldFirstSpawn) {
            this.baseline = baseline; this.revision = baseline.revision(); this.oldSpawn = oldSpawn; this.oldFirstSpawn = oldFirstSpawn;
        }
        void set(String file, String path, Object value) {
            String key=file+":"+path;
            if (Objects.equals(baseline.file(file).get(path),value)) edits.remove(key);
            else edits.put(key,new ConfigurationManager.Change(file,path,value));
        }
        Object value(ConfigurationManager configs, String file, String path) {
            var change = edits.get(file + ":" + path);
            return change == null ? baseline.file(file).get(path) : change.value();
        }
    }
    private static final class Page implements InventoryHolder {
        final Draft draft; final Map<Integer, Consumer<Player>> actions = new HashMap<>(); Inventory inventory;
        UUID owner; boolean pending, result;
        Page(Draft draft) { this.draft = draft; }
        @Override public Inventory getInventory() { return inventory; }
    }
}
