package com.dravorax.essentialsdx.inventory;

import com.dravorax.essentialsdx.command.CommandContext;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.*;
import java.util.logging.*;
import org.bukkit.*;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.*;
import org.bukkit.inventory.*;
import static com.dravorax.essentialsdx.inventory.SnapshotStore.*;

/** Staff can browse both containers offline. An edit always requires a live, owned session. */
public final class InventoryRestoreModule implements Listener, AutoCloseable {
    public static final String FILE = "modules/inventoryrestore/config.yml";
    private static final String SAVE = "essentialsdx.restore.save";
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd MMM uuuu · HH:mm:ss", Locale.ENGLISH).withZone(ZoneOffset.UTC);
    private final ConfigurationManager configs;
    private final MessageService messages;
    private final InventoryAccess access;
    private final PlatformScheduler scheduler;
    private final SnapshotStore store;
    private final Logger log;
    private final String server;
    private final Runnable stop;
    private final Set<UUID> restoring = ConcurrentHashMap.newKeySet();
    private final Map<UUID, Object> queries = new ConcurrentHashMap<>();
    private volatile boolean closed;
    private long minute;

    InventoryRestoreModule(ConfigurationManager configs, MessageService messages, InventoryAccess access,
                           SnapshotStore store, String server, Logger log) {
        this.configs = configs;
        this.messages = messages;
        this.access = access;
        this.scheduler = access.scheduler();
        this.store = store;
        this.server = server;
        this.log = log;
        stop = scheduler.runGlobalAtFixedRate(this::periodic,1200,1200);
    }

    private enum Kind {
        INVENTORY("invrestore","Inventory","inventory",Material.CHEST),
        CHEST("ecrestore","Ender chest","enderchest",Material.ENDER_CHEST);
        final String command, label, key;
        final Material icon;
        Kind(String command, String label, String key, Material icon) {
            this.command = command; this.label = label; this.key = key; this.icon = icon;
        }
        Kind other() { return this == INVENTORY ? CHEST : INVENTORY; }
        ItemStack[] items(SnapshotCodec data) { return this == INVENTORY ? data.inventory() : data.chest(); }
        Inventory live(Player p) { return this == INVENTORY ? p.getInventory() : p.getEnderChest(); }
        boolean apply(Player p) { return p.hasPermission("essentialsdx.restore.apply." + key); }
    }

    private ConfigurationSection config() { return configs.file(FILE); }
    private boolean enabled() { return !closed && config().getBoolean("enabled",true); }
    private boolean canView(Player viewer, Kind kind) {
        return enabled() && config().getBoolean("commands." + kind.command,true)
                && viewer.hasPermission("essentialsdx.command." + kind.command);
    }
    private void tell(Player p, String text) { messages.sendRaw(p, "<aqua>Restore</aqua> <muted>·</muted> " + text); }

    private void periodic() {
        int interval = config().getInt("periodic-minutes",15);
        if (!enabled() || interval < 1 || ++minute % interval != 0) return;
        int delay = 1;
        for (var player : Bukkit.getOnlinePlayers()) {
            scheduler.runLaterEntity(player, () -> {
                if (enabled() && config().getInt("periodic-minutes",15) > 0) auto(player,Reason.PERIODIC);
            }, () -> {}, delay);
            delay = delay % 1000 + 1;
        }
    }
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void death(PlayerDeathEvent event) { auto(event.getEntity(),Reason.DEATH); }
    @EventHandler(priority = EventPriority.MONITOR)
    public void join(PlayerJoinEvent event) {
        var p = event.getPlayer();
        if (enabled()) scheduler.runLaterEntity(p, () -> auto(p,Reason.JOIN), () -> {}, 60);
    }
    @EventHandler(priority = EventPriority.LOWEST)
    public void quit(PlayerQuitEvent event) {
        queries.remove(event.getPlayer().getUniqueId());
        auto(event.getPlayer(),Reason.QUIT);
    }
    @EventHandler(priority = EventPriority.MONITOR)
    public void chestClosed(InventoryCloseEvent event) {
        if (event.getPlayer() instanceof Player p && event.getInventory().getType() == InventoryType.ENDER_CHEST
                && event.getInventory().equals(p.getEnderChest())) auto(p,Reason.ENDER_CHEST);
    }
    private void auto(Player p, Reason reason) {
        if (!enabled() || !config().getBoolean("capture." + reason.name().toLowerCase(Locale.ROOT),true)
                || access.session().apply(p.getUniqueId()) == null || (reason != Reason.DEATH && p.isDead())) return;
        save(p,reason,"",SnapshotCodec.capture(p));
    }

    private static int count(ItemStack[] items) {
        return (int)Arrays.stream(items).filter(Objects::nonNull).count();
    }
    private CompletableFuture<Entry> save(Player p, Reason reason, String actor, SnapshotCodec data) {
        var row = new Entry(UUID.randomUUID(),p.getUniqueId(),p.getName(),System.currentTimeMillis(),reason,
                server,p.getWorld().getName(),count(data.inventory()),count(data.chest()),actor);
        CompletableFuture<Entry> result;
        try {
            result = store.save(row,data.encode(),config().getInt("max-per-player",60),
                    config().getInt("retention-days",14)).thenApply(saved -> saved ? row : null);
        } catch (RuntimeException failure) { result = CompletableFuture.failedFuture(failure); }
        return result.whenComplete((ignored,error) -> {
            if (error != null) log.log(Level.WARNING,"Could not save " + reason + " snapshot for " + row.owner(),error);
        });
    }

    public List<String> suggestions(CommandContext context) {
        if (context.arguments().length <= 1) return Bukkit.getOnlinePlayers().stream()
                .filter(p -> !(context.sender() instanceof Player viewer) || viewer.canSee(p))
                .map(Player::getName).sorted().toList();
        return context.arguments().length == 2 && context.sender().hasPermission(SAVE) ? List.of("save") : List.of();
    }
    public boolean inventory(CommandContext context) { return command(context,Kind.INVENTORY); }
    public boolean enderChest(CommandContext context) { return command(context,Kind.CHEST); }

    private boolean command(CommandContext context, Kind kind) {
        context.player().ifPresent(viewer -> {
            if (context.arguments().length < 1 || context.arguments().length > 2 ||
                    context.arguments().length == 2 && !context.lowerArgument(1).equals("save")) {
                tell(viewer,"Use /" + kind.command + " [player name or UUID] [save].");
                return;
            }
            String name = context.argument(0);
            UUID id;
            try { id = UUID.fromString(name); }
            catch (IllegalArgumentException notUuid) {
                Player online = Bukkit.getPlayerExact(name);
                id = online == null ? null : online.getUniqueId();
            }
            var browser = new Browser(viewer);
            if (!browser.allowed(kind)) { tell(viewer,"Your session is unavailable."); return; }
            if (context.arguments().length == 2) browser.manual(id,kind);
            else browser.browse(id,name,kind);
        });
        return true;
    }

    private static String reason(Reason reason) {
        return switch (reason) {
            case DEATH -> "Death";
            case JOIN -> "Join";
            case QUIT -> "Logout";
            case PERIODIC -> "Automatic";
            case MANUAL -> "Staff backup";
            case BEFORE_RESTORE -> "Before restore";
            case ENDER_CHEST -> "Ender chest closed";
        };
    }
    private static Material icon(Reason reason) {
        return switch (reason) {
            case DEATH -> Material.SKELETON_SKULL;
            case JOIN -> Material.OAK_DOOR;
            case QUIT -> Material.DARK_OAK_DOOR;
            case PERIODIC -> Material.CLOCK;
            case MANUAL -> Material.WRITABLE_BOOK;
            case BEFORE_RESTORE -> Material.TOTEM_OF_UNDYING;
            case ENDER_CHEST -> Material.ENDER_CHEST;
        };
    }

    private final class Browser {
        final Player viewer;
        final Object session;
        final long revision = configs.revision();
        Browser(Player viewer) { this.viewer = viewer; session = access.token(viewer); }
        boolean allowed(Kind kind) {
            return revision == configs.revision() && canView(viewer,kind) && access.current(viewer,session);
        }

        private void manual(UUID id, Kind kind) {
            Player target = id == null ? null : Bukkit.getPlayer(id);
            if (!viewer.hasPermission(SAVE)) { messages.send(viewer,"error.no-permission"); return; }
            if (target == null || !access.owns(target) || access.token(target) == null || target.isDead()) {
                tell(viewer,"The player must be online on this worker and in your tick region."); return;
            }
            save(target,Reason.MANUAL,viewer.getName(),SnapshotCodec.capture(target)).whenComplete((row,error) ->
                    scheduler.runEntity(viewer, () -> {
                        if (!allowed(kind)) return;
                        if (error != null || row == null) tell(viewer,"Backup failed. Check the server log.");
                        else tell(viewer,"<lime>Saved both containers for " + row.name() + ".</lime>");
                    }, () -> {}));
        }

        private void browse(UUID id, String name, Kind kind) {
            if (queries.putIfAbsent(viewer.getUniqueId(),this) != null) { tell(viewer,"A lookup is already running."); return; }
            var previous = viewer.getOpenInventory().getTopInventory();
            store.history(id,name).whenComplete((history,error) -> scheduler.runEntity(viewer, () -> {
                if (!queries.remove(viewer.getUniqueId(),this) || !allowed(kind)
                        || !previous.equals(viewer.getOpenInventory().getTopInventory())) return;
                if (error != null) { failure(error); return; }
                if (history.ambiguous()) { tell(viewer,"Several players used that name. Use the exact UUID."); return; }
                if (history.entries().isEmpty()) { tell(viewer,"No snapshots found. Use /" + kind.command + " [player] save to make one."); return; }
                timeline(history,kind,0,null);
            }, () -> queries.remove(viewer.getUniqueId(),this)));
        }

        void failure(Throwable error) {
            log.log(Level.WARNING,"Could not load inventory history",error);
            tell(viewer,"This backup could not be loaded. No changes were made.");
        }

        private void timeline(History history, Kind kind, int page, Reason filter) {
            if (!allowed(kind)) return;
            var rows = history.entries().stream().filter(r -> filter == null || r.reason() == filter).toList();
            int start = page * 36;
            var name = history.entries().getFirst().name();
            var menu = new Chest(viewer,messages,config(),"<title>" + kind.label + " · " + name + "</title>",54);
            menu.trim(0,8); menu.trim(45,53);
            menu.button(4,"history",kind.icon,"<aqua><player> · <count> snapshots</aqua>",
                    Map.of("player",name,"count",rows.size(),"uuid",history.owner(),"page",page + 1),
                    "<body>Newest first · Page <page></body>","<muted><uuid></muted>","<muted>Click a snapshot to inspect its slots.</muted>");
            for (int i = start; i < Math.min(start + 36,rows.size()); i++) {
                Entry row = rows.get(i);
                menu.button(9 + i - start,"snapshot",icon(row.reason()),"<aqua><reason></aqua> <muted>·</muted> <body><date> UTC</body>",
                        values(row,kind),"<muted><server> · <world></muted>", "",
                        "<body>Inventory · <inventory> occupied slots</body>", "<body>Ender chest · <chest> occupied slots</body>",
                        "<muted>Saved by <actor></muted>", "<lime>Inspect <kind></lime>");
            }
            if (page > 0) menu.button(45,"previous",Material.ARROW,"<aqua>Previous page</aqua>",Map.of());
            if (start + 36 < rows.size()) menu.button(53,"next",Material.ARROW,"<aqua>Next page</aqua>",Map.of());
            menu.button(47,"filter",Material.HOPPER,"<yellow>Filter · <filter></yellow>",
                    Map.of("filter",filter == null ? "All" : reason(filter)),
                    "<body>Click to cycle through saved events.</body>","<muted>Right click to show all.</muted>");
            menu.button(49,"refresh",Material.SPYGLASS,"<aqua>Refresh history</aqua>",Map.of());
            toggle(menu,kind);
            var filters = history.entries().stream().map(Entry::reason).distinct().toList();
            menu.show(event -> {
                int slot = event.getRawSlot();
                boolean reset = event.isRightClick();
                menu.later(scheduler, () -> {
                    if (!allowed(kind)) { viewer.closeInventory(); return; }
                    if (slot == 45 && page > 0) timeline(history,kind,page-1,filter);
                    else if (slot == 53 && start + 36 < rows.size()) timeline(history,kind,page+1,filter);
                    else if (slot == 47) {
                        int next = filter == null ? 0 : filters.indexOf(filter)+1;
                        timeline(history,kind,0,reset || next >= filters.size() ? null : filters.get(next));
                    } else if (slot == 49) browse(history.owner(),name,kind);
                    else if (slot == 51 && canView(viewer,kind.other())) timeline(history,kind.other(),page,filter);
                    else if (slot >= 9 && slot < 45 && start + slot - 9 < rows.size()) {
                        Entry row = rows.get(start + slot - 9);
                        if (queries.putIfAbsent(viewer.getUniqueId(),this) != null) return;
                        store.load(row).whenComplete((bytes,error) -> scheduler.runEntity(viewer, () -> {
                            if (!queries.remove(viewer.getUniqueId(),this) || !menu.current() || !allowed(kind)) return;
                            if (error != null) { failure(error); return; }
                            if (bytes == null) { tell(viewer,"Snapshot expired. Refresh the history."); return; }
                            try { preview(history,page,filter,row,kind,SnapshotCodec.decode(bytes)); }
                            catch (RuntimeException bad) { failure(bad); }
                        }, () -> queries.remove(viewer.getUniqueId(),this)));
                    }
                });
            }, () -> {});
        }

        private void toggle(Chest menu, Kind kind) {
            if (canView(viewer,kind.other())) menu.button(51,"switch",kind.other().icon,"<aqua>View <kind></aqua>",
                    Map.of("kind",kind.other().label),"<muted>Switch containers without changing the time.</muted>");
        }

        private Map<String,Object> values(Entry row, Kind kind) {
            return Map.of("player",row.name(),"date",DATE.format(Instant.ofEpochMilli(row.time())),"kind",kind.label,
                    "reason",reason(row.reason()),"inventory",row.inventory(),"chest",row.chest(),
                    "world",row.world(),"server",row.server(),"actor",row.actor().isEmpty() ? "server" : row.actor());
        }

        private void preview(History history, int page, Reason filter, Entry row, Kind kind, SnapshotCodec data) {
            if (!allowed(kind)) return;
            var menu = new Chest(viewer,messages,config(),"<title>" + row.name() + " · " + kind.label + "</title>",54);
            menu.trim(0,8); menu.trim(45,53);
            if (kind == Kind.INVENTORY) {
                var slots = data.inventory();
                for (int i = 0; i < 4; i++) menu.inventory.setItem(i,slots[39-i]);
                menu.inventory.setItem(5,slots[40]);
                for (int i = 0; i < 36; i++) menu.inventory.setItem(i < 9 ? 36 + i : i,slots[i]);
            } else {
                for (int i = 0; i < 27; i++) menu.inventory.setItem(9+i,data.chest()[i]);
                menu.trim(36,44);
            }
            menu.button(8,"details",Material.CLOCK,"<aqua><reason> · <date> UTC</aqua>",values(row,kind),
                    "<body><player> · <server> · <world></body>", "<muted>Read-only preview. No items can be taken.</muted>");
            menu.button(45,"back",Material.ARROW,"<aqua>Back to history</aqua>",Map.of());
            toggle(menu,kind);
            if (kind.apply(viewer)) menu.button(49,"review",Material.ORANGE_CONCRETE,"<yellow>Review restore</yellow>",values(row,kind),
                    "<body>Replace only <player>'s <kind>.</body>", "<muted>Review the changes before confirming.</muted>");
            else menu.button(49,"locked",Material.IRON_BARS,"<muted>View only</muted>",Map.of());
            menu.show(event -> {
                int slot = event.getRawSlot();
                menu.later(scheduler, () -> {
                    if (!allowed(kind)) { viewer.closeInventory(); return; }
                    if (slot == 45) timeline(history,kind,page,filter);
                    if (slot == 51 && canView(viewer,kind.other())) preview(history,page,filter,row,kind.other(),data);
                    if (slot == 49 && kind.apply(viewer))
                        review(row,kind,data,() -> preview(history,page,filter,row,kind,data));
                });
            }, () -> {});
        }

        private boolean safe(Player target, Object token, Kind kind) {
            return allowed(kind) && kind.apply(viewer) && access.current(target,token) && access.owns(target)
                    && access.available(target) && (target == viewer || InventoryAccess.idle(target))
                    && target.getEnderChest().getViewers().isEmpty()
                    && target.getInventory().getViewers().stream().allMatch(who -> who == target);
        }

        private void review(Entry row, Kind kind, SnapshotCodec saved, Runnable back) {
            var target = Bukkit.getPlayer(row.owner());
            var token = access.token(target);
            if (!safe(target,token,kind)) {
                tell(viewer,"Player must be online here, alive, with menus and inventory viewers closed. Check region ownership.");
                return;
            }
            var previous = SnapshotCodec.capture(target);
            ItemStack[] before = kind.items(previous), after = kind.items(saved);
            int changed = 0;
            for (int i = 0; i < before.length; i++) if (!Objects.equals(before[i],after[i])) changed++;
            if (changed == 0) { tell(viewer,"These slots are already identical."); return; }
            var menu = new Chest(viewer,messages,config(),"<title>Confirm · " + target.getName() + "</title>",27);
            menu.trim(0,8); menu.trim(18,26);
            var values = new HashMap<>(values(row,kind));
            values.put("changed",changed); values.put("before",count(before)); values.put("after",count(after));
            values.put("target",target.getName()); values.put("uuid",row.owner());
            menu.button(11,"abort",Material.RED_CONCRETE,"<red>Go back</red>",values,"<muted>Leave everything unchanged.</muted>");
            menu.button(13,"diff",kind.icon,"<yellow><kind> · <changed> changed slots</yellow>",values,
                    "<body><target> · <reason></body>","<muted><uuid></muted>", "<body><date> UTC · <server></body>",
                    "<body>Occupied slots · <before> → <after></body>", "<muted>Other container stays unchanged.</muted>");
            menu.button(15,"confirm",Material.LIME_CONCRETE,"<lime>Restore <kind></lime>",values,
                    "<yellow>Replaces <target>'s current contents.</yellow>","<body>A safety backup is saved first.</body>",
                    "<muted>To undo, open the Before restore entry.</muted>");
            long deadline = System.nanoTime() + 30_000_000_000L;
            var pending = new boolean[1];
            menu.show(event -> {
                int slot = event.getRawSlot();
                if (pending[0] || event.getClick() != ClickType.LEFT || (slot != 11 && slot != 15)) return;
                pending[0] = true;
                menu.later(scheduler, () -> {
                    if (slot == 11) { back.run(); return; }
                    if (!safe(target,token,kind) || System.nanoTime() >= deadline || !unchanged(target,previous)
                            || !restoring.add(row.owner())) {
                        tell(viewer,"Player state changed or another restore is pending. Review again."); back.run(); return;
                    }
                    menu.button(15,"saving",Material.CLOCK,"<yellow>Saving safety backup…</yellow>",Map.of());
                    save(target,Reason.BEFORE_RESTORE,viewer.getName(),previous).whenComplete((receipt,error) ->
                            scheduler.runEntity(viewer, () -> {
                                try {
                                    if (!menu.current()) return;
                                    if (error != null || receipt == null) { tell(viewer,"Safety backup failed. Restore cancelled."); return; }
                                    if (!safe(target,token,kind) || System.nanoTime() >= deadline || !unchanged(target,previous)) {
                                        tell(viewer,"Player state changed. No items were replaced."); return;
                                    }
                                    apply(target,row,kind,before,after,receipt);
                                } finally {
                                    restoring.remove(row.owner());
                                    if (menu.current()) viewer.closeInventory();
                                }
                            }, () -> restoring.remove(row.owner())));
                });
            }, () -> {});
        }

        private boolean unchanged(Player target, SnapshotCodec previous) {
            return Arrays.equals(previous.inventory(),InventoryAccess.copy(target.getInventory(),41))
                    && Arrays.equals(previous.chest(),InventoryAccess.copy(target.getEnderChest(),27));
        }

        private void apply(Player target, Entry row, Kind kind, ItemStack[] before, ItemStack[] after, Entry receipt) {
            Inventory live = kind.live(target);
            String audit = "Restore " + kind.key + " by " + viewer.getUniqueId() + " for " + row.owner()
                    + " source=" + row.id() + " safety=" + receipt.id();
            try {
                InventoryAccess.replace(live,after);
            } catch (RuntimeException error) {
                try { InventoryAccess.replace(live,before); } catch (RuntimeException rollback) { error.addSuppressed(rollback); }
                log.log(Level.SEVERE,audit + " failed",error);
                tell(viewer,"Restore failed. Check the server log and the safety backup."); return;
            }
            log.info(audit + " complete");
            target.updateInventory();
            tell(viewer,"<lime>Restored " + target.getName() + "'s " + kind.label + ".</lime> Open Before restore to undo.");
            if (target != viewer) tell(target,"Staff restored your " + kind.label + ".");
            messages.sound(viewer,"success",0.6f,1.3f);
        }
    }

    @Override public void close() {
        closed = true;
        stop.run();
        queries.clear();
        store.close();
    }
}
