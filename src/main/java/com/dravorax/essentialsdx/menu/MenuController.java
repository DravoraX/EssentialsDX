package com.dravorax.essentialsdx.menu;

import com.dravorax.essentialsdx.api.model.StoredLocation;
import com.dravorax.essentialsdx.api.service.TeleportService;
import com.dravorax.essentialsdx.api.service.TpaService.PendingRequest;
import com.dravorax.essentialsdx.api.service.TpaService.Direction;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;

public final class MenuController implements Listener, AutoCloseable {
    private record WarpViewer(Player player, MenuSession session, java.util.concurrent.atomic.AtomicBoolean queued) { }
    private final java.util.concurrent.ConcurrentMap<UUID,WarpViewer> warpViewers = new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.concurrent.atomic.AtomicLong warpRefreshVersion = new java.util.concurrent.atomic.AtomicLong();
    private Runnable unwatchWarps=()->{}, unwatchConfig=()->{};
    private volatile boolean closed;
    public void watchWarps(com.dravorax.essentialsdx.storage.LocationRepository repository) {
        unwatchWarps.run();unwatchConfig.run();
        unwatchWarps=repository.onWarpsChanged(this::refreshWarpViews);
        unwatchConfig=configurations.onReload(this::refreshWarpViews);
    }
    private void refreshWarpViews() {
        if(closed)return;
        warpRefreshVersion.incrementAndGet();
        warpViewers.values().forEach(this::queueWarpRefresh);
    }
    private void queueWarpRefresh(WarpViewer viewer) {
            if(closed)return;
            if(!viewer.queued.compareAndSet(false,true))return;
            scheduler.runEntity(viewer.player,()->{
                // Signals arriving while this view is rebuilt must not disappear behind
                // its coalescing flag. Earlier signals are already covered by this read.
                long seen=warpRefreshVersion.get();
                try {
                if(closed||warpViewers.get(viewer.player.getUniqueId())!=viewer)return;
                if(MenuPresentation.currentInventory(messages, viewer.player)!=viewer.session.inventory){warpViewers.remove(viewer.player.getUniqueId(),viewer);return;}
                if(!enabled("warp")||!viewer.player.hasPermission("essentialsdx.command.warp")){MenuPresentation.close(messages, viewer.player);return;}
                openDestinations(viewer.player,destinationSnapshot(warps.list()),viewer.session.page,"modules/warps/menu.yml","warp","Wᴀʀᴘ");
                } finally {
                    viewer.queued.set(false);
                    if(!closed&&warpRefreshVersion.get()!=seen) {
                        WarpViewer current=warpViewers.get(viewer.player.getUniqueId());
                        if(current!=null)queueWarpRefresh(current);
                    }
                }
            },()->{warpViewers.remove(viewer.player.getUniqueId(),viewer);viewer.queued.set(false);});
    }
    private HomeMenuController homeDashboard;
    public void homeDashboard(HomeMenuController controller) { this.homeDashboard = controller; }
    public void renameHomeReview(Player player, String name, String replacement) {
        if (homeDashboard != null) homeDashboard.renameReview(player, name, replacement);
    }

    public void openHomeEditor(Player player, String name) {
        if (homeDashboard != null) homeDashboard.edit(player, name);
    }

    public void openHomeIconPicker(Player player, String name, String query) {
        if (homeDashboard != null) homeDashboard.searchIcons(player, name, query);
    }
    private final ConfigurationManager configurations;
    private final MessageService messages;
    private final TeleportService teleports;
    private final com.dravorax.essentialsdx.api.service.HomeService homes;
    private final com.dravorax.essentialsdx.api.service.WarpService warps;
    private final com.dravorax.essentialsdx.platform.PlatformScheduler scheduler;

    public MenuController(final ConfigurationManager configurations, final MessageService messages,
                          final TeleportService teleports,
                          final com.dravorax.essentialsdx.platform.PlatformScheduler scheduler,
                          final com.dravorax.essentialsdx.api.service.HomeService homes,
                          final com.dravorax.essentialsdx.api.service.WarpService warps) {
        this.configurations = configurations;
        this.messages = messages;
        this.teleports = teleports;
        this.scheduler = scheduler;
        this.homes = homes;
        this.warps = warps;
    }

    public void openHomes(final Player player, final Map<String, StoredLocation> homes) {
        if (homeDashboard != null) { homeDashboard.open(player); return; }
        openDestinations(player, destinationSnapshot(homes), 0,
                "modules/homes/menu.yml", "home", "Hᴏᴍᴇ");
    }

    public void openWarps(final Player player, final Map<String, StoredLocation> warps) {
        openDestinations(player, destinationSnapshot(warps), 0,
                "modules/warps/menu.yml", "warp", "Wᴀʀᴘ");
    }

    public void openRtp(final Player player, final Consumer<String> confirmAction) {
        final String menuFile = "modules/rtp/menu.yml";
        final String worldsFile = "modules/rtp/worlds.yml";
        final MenuSession holder = session(player, "rtp");
        final int size = normalizeSize(configurations.file(menuFile).getInt("size", 54));
        final Inventory inventory = MenuPresentation.create(messages, holder, size,
                messages.configuredLegacy(menuFile, "title", "Cʜᴏᴏsᴇ A Wᴏʀʟᴅ"), "rtp");
        holder.inventory(inventory);
        fill(inventory, menuFile);
        final int closeSlot = setConfiguredItem(inventory, menuFile, "close", size - 5,
                Material.RED_DYE, Map.of());
        holder.action(closeSlot, (clicker, click) -> { });
        final ConfigurationSection destinations = configurations.file(worldsFile)
                .getConfigurationSection("destinations");
        int available = 0;
        if (destinations != null) {
            for (final String id : destinations.getKeys(false)) {
                if (!destinations.getBoolean(id + ".enabled", true)) {
                    continue;
                }
                final String permission = destinations.getString(id + ".permission", "");
                if (permission != null && !permission.isBlank() && !player.hasPermission(permission)) {
                    continue;
                }
                final String worldName = destinations.getString(id + ".world", "");
                if (Bukkit.getWorld(worldName) == null) {
                    continue;
                }
                final int slot = MenuSlots.claim(destinations.getInt(id + ".slot", available), size, holder.controls);
                final Material icon = material(destinations.getString(id + ".material", "GRASS_BLOCK"),
                        Material.GRASS_BLOCK);
                final Map<String, Object> values = rtpValues(destinations, id);
                inventory.setItem(slot, item(icon,
                        destinations.getString(id + ".name", "<lime>" + id + "</lime>"),
                        destinations.getStringList(id + ".lore"), values));
                holder.action(slot, (clicker, click) -> confirmAction.accept(id));
                available++;
            }
        }
        if (available == 0) {
            final int emptySlot = MenuSlots.claim(configurations.file(menuFile).getInt("empty-slot", 22),
                    size, holder.controls);
            inventory.setItem(emptySlot, configuredItem(menuFile, "empty", Material.BARRIER, Map.of()));
        }
        show(player, holder);
        messages.sound(player, "menu-open", 0.45f, 1.25f);
    }

    private Map<String, Object> rtpValues(final ConfigurationSection destinations, final String id) {
        final String root = id + '.';
        return Map.of(
                "destination", destinations.getString(root + "display-name", id),
                "world", destinations.getString(root + "world", id),
                "minimum", destinations.getInt(root + "minimum-radius",
                        configurations.file("modules/rtp/config.yml").getInt("minimum-radius", 500)),
                "maximum", destinations.getInt(root + "maximum-radius",
                        configurations.file("modules/rtp/config.yml").getInt("maximum-radius", 5000)),
                "attempts", destinations.getInt(root + "maximum-attempts",
                        configurations.file("modules/rtp/config.yml").getInt("maximum-attempts", 24)));
    }

    public void openTpaPlayers(final Player player, final List<Player> candidates,
                               final Consumer<Player> requestAction) {
        openTpaPlayers(player, candidates, Direction.TO_TARGET, requestAction);
    }

    public void openTpaPlayers(final Player player, final List<Player> candidates,
                               final Direction direction, final Consumer<Player> requestAction) {
        openTpaPlayerPage(player, candidates.stream()
                .map(candidate -> new TpaCandidate(candidate.getUniqueId(), candidate.getName())).toList(),
                0, direction, requestAction);
    }

    public void openPendingTpa(final Player player, final List<PendingRequest> requests,
                               final Consumer<PendingRequest> acceptAction, final Consumer<PendingRequest> denyAction) {
        openPendingTpaPage(player, List.copyOf(requests), 0, acceptAction, denyAction);
    }

    private void openPendingTpaPage(final Player player, final List<PendingRequest> requests, final int requestedPage,
                                    final Consumer<PendingRequest> acceptAction, final Consumer<PendingRequest> denyAction) {
        final String file = "modules/teleport/tpa-menu.yml";
        final MenuSession holder = session(player, "tpa");
        final int size = normalizeSize(configurations.file(file).getInt("size", 54));
        final List<Integer> slots = selectorSlots(file, size);
        final int pageSize = slots.size();
        final int pageCount = Math.max(1, (requests.size() + pageSize - 1) / pageSize);
        final int page = Math.max(0, Math.min(pageCount - 1, requestedPage));
        final Inventory inventory = MenuPresentation.create(messages, holder, size,
                messages.configuredLegacy(file, "title", "Tᴇʟᴇᴘᴏʀᴛ Rᴇǫᴜᴇsᴛs"), "tpa-requests");
        holder.inventory(inventory);
        selectorHeader(inventory, file, page, pageCount, requests.size());
        final long now = System.currentTimeMillis();
        final int from = page * pageSize;
        for (int index = from; index < Math.min(requests.size(), from + pageSize); index++) {
            final PendingRequest request = requests.get(index);
            final long seconds = Math.max(0L, (request.expiresAtEpochMilli() - now + 999L) / 1000L);
            final String direction = request.direction() == com.dravorax.essentialsdx.api.service.TpaService.Direction.TO_TARGET
                    ? "They teleport to you" : "You teleport to them";
            final ItemStack stack = configuredItem(file, "request", Material.ENDER_PEARL, Map.of(
                    "player", request.senderName(), "direction", direction, "seconds", seconds));
            final int slot = slots.get(index - from);
            inventory.setItem(slot, stack);
            holder.action(slot, (clicker, click) -> {
                if (click.isRightClick()) {
                    denyAction.accept(request);
                } else {
                    acceptAction.accept(request);
                }
            });
            holder.secondary.put(slot, "Deny " + request.senderName());
        }
        final int navigationStart = size - 9;
        fillNavigation(inventory, navigationStart, size, file);
        if (page > 0) {
            inventory.setItem(navigationStart, configuredItem(file, "previous", Material.ORANGE_DYE, Map.of()));
            holder.action(navigationStart,
                    (clicker, click) -> openPendingTpaPage(clicker, requests, page - 1, acceptAction, denyAction));
        }
        if (page + 1 < pageCount) {
            inventory.setItem(size - 1, configuredItem(file, "next", Material.LIME_DYE, Map.of()));
            holder.action(size - 1,
                    (clicker, click) -> openPendingTpaPage(clicker, requests, page + 1, acceptAction, denyAction));
        }
        inventory.setItem(size - 5, configuredItem(file, "close", Material.BARRIER, Map.of()));
        holder.action(size - 5, (clicker, click) -> { });
        show(player, holder);
        messages.sound(player, "menu-open", 0.45f, 1.25f);
    }

    private void openTpaPlayerPage(final Player player, final List<TpaCandidate> candidates, final int requestedPage,
                                   final Direction direction, final Consumer<Player> requestAction) {
        final String file = "modules/teleport/tpa-menu.yml";
        final MenuSession holder = session(player, "tpa");
        final int size = normalizeSize(configurations.file(file).getInt("size", 54));
        final List<Integer> slots = selectorSlots(file, size);
        final int pageSize = slots.size();
        final int pageCount = Math.max(1, (candidates.size() + pageSize - 1) / pageSize);
        final int page = Math.max(0, Math.min(pageCount - 1, requestedPage));
        final Inventory inventory = MenuPresentation.create(messages, holder, size,
                messages.configuredLegacy(file, "title", "Tᴇʟᴇᴘᴏʀᴛ Rᴇǫᴜᴇsᴛs"), "tpa-players");
        holder.inventory(inventory);
        selectorHeader(inventory, file, page, pageCount, candidates.size());
        final int from = page * pageSize;
        final int to = Math.min(candidates.size(), from + pageSize);
        for (int index = from; index < to; index++) {
            final TpaCandidate candidate = candidates.get(index);
            final ItemStack stack = configuredItem(file, "player", Material.PLAYER_HEAD,
                    Map.of("player", candidate.name()));
            if (direction == Direction.TARGET_TO_SENDER) {
                final ItemMeta meta = stack.getItemMeta();
                final List<String> lore = configurations.file(file).isList("player-here-lore")
                        ? configurations.file(file).getStringList("player-here-lore")
                        : List.of("<muted>Ask this player to teleport <body>to you</body>.</muted>",
                                "", "<green>Click to send</green>");
                meta.setLore(lore.stream().map(line -> messages.menuLegacy(line, Map.of("player", candidate.name()))).toList());
                stack.setItemMeta(meta);
            }
            if (stack.getItemMeta() instanceof SkullMeta skull) {
                skull.setOwningPlayer(Bukkit.getOfflinePlayer(candidate.id()));
                stack.setItemMeta(skull);
            }
            final int slot = slots.get(index - from);
            inventory.setItem(slot, stack);
            holder.action(slot, (clicker, click) -> {
                final Player target = Bukkit.getPlayer(candidate.id());
                if (target == null || !target.isOnline() || !clicker.canSee(target)) {
                    messages.send(clicker, "error.player-not-found", Map.of("player", candidate.name()));
                } else {
                    requestAction.accept(target);
                }
            });
        }
        final int navigationStart = size - 9;
        fillNavigation(inventory, navigationStart, size, file);
        if (page > 0) {
            inventory.setItem(navigationStart, configuredItem(file, "previous", Material.ORANGE_DYE, Map.of()));
            holder.action(navigationStart,
                    (clicker, click) -> openTpaPlayerPage(clicker, candidates, page - 1, direction, requestAction));
        }
        inventory.setItem(size - 5, configuredItem(file, "close", Material.BARRIER, Map.of()));
        holder.action(size - 5, (clicker, click) -> { });
        if (page + 1 < pageCount) {
            inventory.setItem(size - 1, configuredItem(file, "next", Material.LIME_DYE, Map.of()));
            holder.action(size - 1,
                    (clicker, click) -> openTpaPlayerPage(clicker, candidates, page + 1, direction, requestAction));
        }
        show(player, holder);
        messages.sound(player, "menu-open", 0.45f, 1.25f);
    }

    private void openDestinations(final Player player, final List<Map.Entry<String, StoredLocation>> destinations,
                                  final int requestedPage, final String menuFile, final String materialKey,
                                  final String kind) {
        final MenuSession holder = session(player, materialKey);
        final int size = normalizeSize(configurations.file(menuFile).getInt("size", 54));
        final boolean warp = materialKey.equals("warp");
        final var options = configurations.file(menuFile);
        final List<Map.Entry<String,StoredLocation>> entries = warp ? destinations.stream()
                .filter(entry -> com.dravorax.essentialsdx.warp.WarpMenuOptions.listed(entry.getKey(), options))
                .filter(entry -> !options.getBoolean("hide-locked", true) || com.dravorax.essentialsdx.warp.WarpMenuOptions.allowed(player,entry.getKey(),options))
                .sorted(java.util.Comparator.<Map.Entry<String,StoredLocation>>comparingInt(entry -> options.getInt(com.dravorax.essentialsdx.warp.WarpMenuOptions.entry(entry.getKey())+"order",0))).toList() : destinations;
        List<Integer> slots = selectorSlots(menuFile, size);
        if(warp&&options.getBoolean("center-small-menus",false)&&entries.size()<=3)
            slots=MenuSlots.centered(Math.max(1,entries.size()),size).stream().map(slot->size>=36?slot+9:slot).filter(slot->slot!=4&&slot<size-9).toList();
        final int pageSize = slots.size();
        final int pageCount = Math.max(1, (entries.size() + pageSize - 1) / pageSize);
        final int page = Math.max(0, Math.min(pageCount - 1, requestedPage));
        final String title = messages.configuredLegacy(menuFile, "title", kind + "s");
        final Inventory inventory = MenuPresentation.create(messages, holder, size, title, kind.toLowerCase(java.util.Locale.ROOT));
        holder.inventory(inventory);
        fill(inventory, menuFile);
        selectorHeader(inventory, menuFile, page, pageCount, entries.size());
        holder.page=page;

        final Material destinationMaterial = material(configurations.file(menuFile)
                .getString(materialKey + "-material", "ENDER_PEARL"), Material.ENDER_PEARL);
        final Material previousMaterial = material(configurations.file(menuFile)
                .getString("previous-material", "ARROW"), Material.ARROW);
        final Material nextMaterial = material(configurations.file(menuFile)
                .getString("next-material", "ARROW"), Material.ARROW);
        final Material closeMaterial = material(configurations.file(menuFile)
                .getString("close-material", "BARRIER"), Material.BARRIER);
        final int from = page * pageSize;
        final int to = Math.min(entries.size(), from + pageSize);
        for (int index = from; index < to; index++) {
            final Map.Entry<String, StoredLocation> entry = entries.get(index);
            final int slot = slots.get(index - from);
            final Map<String, Object> values = Map.of(
                    "destination", entry.getKey(),
                    "world", entry.getValue().world(),
                    "x", Math.round(entry.getValue().x()),
                    "y", Math.round(entry.getValue().y()),
                    "z", Math.round(entry.getValue().z()));
            String path=com.dravorax.essentialsdx.warp.WarpMenuOptions.entry(entry.getKey());
            boolean unlocked=!warp||com.dravorax.essentialsdx.warp.WarpMenuOptions.allowed(player,entry.getKey(),options);
            inventory.setItem(slot, warp ? item(unlocked?material(options.getString(path+"material"),destinationMaterial):Material.GRAY_DYE,
                    options.getString(path+"name",options.getString("entry-name","<aqua><destination></aqua>")),
                    !unlocked?List.of("<red>Permission required.</red>","<muted>Ask staff how to unlock this destination.</muted>")
                            :options.isList(path+"lore")?options.getStringList(path+"lore"):options.getStringList("entry-lore"),values)
                    : configuredItem(menuFile,"entry",destinationMaterial,values));
            holder.action(slot, (clicker, click) -> {
                if(warp&&!com.dravorax.essentialsdx.warp.WarpMenuOptions.allowed(clicker,entry.getKey(),configurations.file(menuFile))){messages.send(clicker,"error.no-permission");return;}
                final var current = materialKey.equals("home")
                        ? homes.find(clicker.getUniqueId(), entry.getKey()) : warps.find(entry.getKey());
                if (current.isEmpty() || !current.get().equals(entry.getValue())) {
                    messages.send(clicker, "error.no-destination");
                    return;
                }
                teleports.request(clicker, current.get(), materialKey, () -> selectionCurrent(clicker, holder)
                        && (materialKey.equals("home") ? homes.find(clicker.getUniqueId(), entry.getKey())
                        : warps.find(entry.getKey())).filter(current.get()::equals).isPresent()
                        &&(!warp||com.dravorax.essentialsdx.warp.WarpMenuOptions.allowed(clicker,entry.getKey(),configurations.file(menuFile))));
            });
        }

        final int navigationStart = size - 9;
        fillNavigation(inventory, navigationStart, size, menuFile);
        if (page > 0) {
            inventory.setItem(navigationStart, configuredItem(menuFile, "previous", previousMaterial, Map.of()));
            holder.action(navigationStart,
                    (clicker, click) -> openDestinations(clicker, warp?destinationSnapshot(warps.list()):destinations, page - 1,
                            menuFile, materialKey, kind));
        }
        inventory.setItem(size - 5, item(closeMaterial,
                configurations.file(menuFile).getString("close-name", "<red>Cʟᴏsᴇ</red>"),
                List.of("<muted>Page " + (page + 1) + " of " + pageCount + "</muted>")));
        holder.action(size - 5, (clicker, click) -> { });
        if (page + 1 < pageCount) {
            inventory.setItem(size - 1, configuredItem(menuFile, "next", nextMaterial, Map.of()));
            holder.action(size - 1,
                    (clicker, click) -> openDestinations(clicker, warp?destinationSnapshot(warps.list()):destinations, page + 1,
                            menuFile, materialKey, kind));
        }
        if(warp&&options.getBoolean("refresh-button",true)) {
            inventory.setItem(size-7,configuredItem(menuFile,"refresh",Material.SUNFLOWER,Map.of()));
            holder.action(size-7,(clicker,click)->openDestinations(clicker,destinationSnapshot(warps.list()),page,menuFile,materialKey,kind));
        }
        show(player, holder);
        if(warp)warpViewers.put(player.getUniqueId(),new WarpViewer(player,holder,new java.util.concurrent.atomic.AtomicBoolean()));
        messages.sound(player, "menu-open", 0.45f, 1.25f);
    }

    private ItemStack item(final Material material, final String name, final List<String> lore) {
        return item(material, name, lore, Map.of());
    }

    private ItemStack item(final Material material, final String name, final List<String> lore,
                           final Map<String, ?> values) {
        final ItemStack stack = new ItemStack(material);
        final ItemMeta meta = stack.getItemMeta();
        meta.setDisplayName(messages.menuLegacy(name, values));
        if (!lore.isEmpty()) {
            meta.setLore(lore.stream().map(line -> messages.menuLegacy(line, values)).toList());
        }
        stack.setItemMeta(meta);
        return stack;
    }

    private int setConfiguredItem(final Inventory inventory, final String file, final String key,
                                  final int fallbackSlot, final Material fallbackMaterial,
                                  final Map<String, ?> values) {
        final int slot = MenuSlots.claim(configurations.file(file).getInt(key + "-slot", fallbackSlot),
                inventory.getSize(), ((MenuSession) inventory.getHolder()).controls);
        inventory.setItem(slot, configuredItem(file, key, fallbackMaterial, values));
        return slot;
    }

    private ItemStack configuredItem(final String file, final String key, final Material fallbackMaterial,
                                     final Map<String, ?> values) {
        final Material selected = material(configurations.file(file)
                .getString(key + "-material", fallbackMaterial.name()), fallbackMaterial);
        final String name = configurations.file(file).getString(key + "-name", key);
        final List<String> lore = configurations.file(file).getStringList(key + "-lore");
        return item(selected, name, lore, values);
    }

    private void fillNavigation(final Inventory inventory, final int from, final int to, final String menuFile) {
        if (!configurations.file(menuFile).getBoolean("fill-unused-slots", false)) return;
        final Material material = material(configurations.file(menuFile)
                .getString("filler-material", "BLACK_STAINED_GLASS_PANE"), Material.BLACK_STAINED_GLASS_PANE);
        final ItemStack filler = item(material, " ", List.of());
        for (int slot = from; slot < to; slot++) {
            inventory.setItem(slot, filler);
        }
    }

    private void fill(final Inventory inventory, final String menuFile) {
        fillNavigation(inventory, 0, inventory.getSize(), menuFile);
    }

    private List<Integer> selectorSlots(final String file, final int size) {
        // Older third-party layouts without content-slots keep their dense coordinates.
        if (!configurations.file(file).isList("content-slots"))
            return java.util.stream.IntStream.range(0, size - 9).boxed().toList();
        final var reserved = new java.util.HashSet<Integer>();
        reserved.add(4);
        for (int slot = size - 9; slot < size; slot++) reserved.add(slot);
        return MenuSlots.content(configurations.file(file).getIntegerList("content-slots"), size, reserved);
    }

    private void selectorHeader(final Inventory inventory, final String file, final int page, final int pages, final int count) {
        if (configurations.file(file).isString("header-name"))
            inventory.setItem(4, configuredItem(file, "header", Material.COMPASS, Map.of("page", page + 1, "pages", pages)));
        if (count == 0 && configurations.file(file).isList("content-slots")
                && configurations.file(file).isString("empty-name"))
            inventory.setItem(22 < inventory.getSize() - 9 ? 22 : 13,
                    configuredItem(file, "empty", Material.PAPER, Map.of()));
    }

    @EventHandler(ignoreCancelled = true)
    public void onClick(final InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof MenuSession session)) {
            return;
        }
        final boolean cancelled = event.isCancelled();
        event.setCancelled(true);
        if (!cancelled && event.getWhoClicked() instanceof Player player)
            select(player, session, event.getRawSlot(), event.getClick());
    }

    private void show(Player player, MenuSession session) {
        MenuPresentation.open(messages, player, session.inventory, session.actions.keySet(), session.secondary, null,
                (slot, click) -> select(player, session, slot, click), () -> warpViewers.computeIfPresent(
                        player.getUniqueId(), (id, viewer) -> viewer.session == session ? null : viewer));
    }

    private void select(Player player, MenuSession session, int slot, ClickType click) {
        if (closed || session.pending || !session.owner.equals(player.getUniqueId()) || !player.isOnline()
                || (click != ClickType.LEFT && click != ClickType.RIGHT)
                || slot < 0 || slot >= session.inventory.getSize()) return;
        final MenuAction action = session.action(slot);
        if (action != null) {
            // Actor-owned admission: one queued task per view, not one per packet.
            // No global session map or repeating cleanup task is needed.
            session.pending = true;
            MenuTransitions.nextTick(messages, scheduler, player, session.inventory, () -> {
                if (!player.isOnline()) return;
                MenuPresentation.close(messages, player);
                if (!player.isOnline()) return;
                // Closing can invoke other plugins, so recheck access/revision afterward.
                if (configurations.revision() != session.revision) {
                    messages.send(player, "error.action-recheck");
                } else if (!enabled(session.command)) {
                    messages.send(player, "error.module-disabled", Map.of("module", session.command));
                } else if (player.hasPermission(session.permission)) {
                    action.accept(player, click);
                } else {
                    messages.send(player, "error.no-permission");
                }
            });
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onDrag(final InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof MenuSession) {
            event.setCancelled(true);
        }
    }
    @EventHandler public void closed(org.bukkit.event.inventory.InventoryCloseEvent event) {
        warpViewers.computeIfPresent(event.getPlayer().getUniqueId(),(id,viewer)->viewer.session.inventory==event.getInventory()?null:viewer);
    }
    @EventHandler public void quit(org.bukkit.event.player.PlayerQuitEvent event){warpViewers.remove(event.getPlayer().getUniqueId());}
    @Override public void close(){closed=true;unwatchWarps.run();unwatchConfig.run();warpViewers.clear();}

    private static Material material(final String configured, final Material fallback) {
        final Material material = Material.matchMaterial(configured == null ? "" : configured);
        return material == null || !material.isItem() ? fallback : material;
    }

    private boolean enabled(final String command) {
        final String module = switch (command) {
            case "home" -> "homes";
            case "warp" -> "warps";
            case "tpa" -> "teleport";
            default -> command;
        };
        final var config = configurations.file("modules/" + module + "/config.yml");
        return config.getBoolean("enabled", true) && (command.equals("tpa")
                || config.getBoolean("commands." + command, true)); // TPA actions recheck their specific command.
    }

    private record TpaCandidate(UUID id, String name) { }

    private static List<Map.Entry<String, StoredLocation>> destinationSnapshot(final Map<String, StoredLocation> entries) {
        return entries.entrySet().stream().map(entry -> Map.entry(entry.getKey(), entry.getValue())).toList();
    }

    private MenuSession session(final Player player, final String command) {
        return new MenuSession(player.getUniqueId(), configurations.revision(), command);
    }

    private boolean selectionCurrent(final Player player, final MenuSession session) {
        return player.isOnline() && session.owner.equals(player.getUniqueId())
                && configurations.revision() == session.revision && enabled(session.command)
                && player.hasPermission(session.permission);
    }

    private static int normalizeSize(final int configured) {
        final int clamped = Math.max(27, Math.min(54, configured));
        return clamped - clamped % 9;
    }

    private static final class MenuSession implements InventoryHolder {
        private final Map<Integer, MenuAction> actions = new LinkedHashMap<>();
        private final Map<Integer, String> secondary = new LinkedHashMap<>();
        private final java.util.Set<Integer> controls = new java.util.HashSet<>();
        private Inventory inventory;
        private final String permission;
        private final String command;
        private final UUID owner;
        private final long revision;
        private boolean pending;
        private int page;

        private MenuSession(final UUID owner, final long revision, final String command) {
            this.owner = owner;
            this.revision = revision;
            this.command = command;
            this.permission = "essentialsdx.command." + command;
        }

        private void inventory(final Inventory inventory) {
            this.inventory = inventory;
        }

        private void action(final int slot, final MenuAction action) {
            actions.put(slot, action);
        }

        private MenuAction action(final int slot) {
            return actions.get(slot);
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }

    @FunctionalInterface
    private interface MenuAction {
        void accept(Player player, ClickType click);
    }
}
