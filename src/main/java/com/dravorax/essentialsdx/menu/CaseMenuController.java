package com.dravorax.essentialsdx.menu;

import com.dravorax.essentialsdx.api.model.StoredLocation;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.moderation.CasePage;
import com.dravorax.essentialsdx.moderation.CaseRecord;
import com.dravorax.essentialsdx.moderation.ModerationDeniedException;
import com.dravorax.essentialsdx.moderation.ModerationRepository;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import com.dravorax.essentialsdx.region.RegionProviderRegistry;
import com.dravorax.essentialsdx.teleport.TeleportCoordinator;
import com.dravorax.essentialsdx.user.PlayerProfileRepository;
import com.dravorax.essentialsdx.user.UserStateService;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.SkullMeta;

/** Bounded SQL pages; private text prompts and exact-revision, single-use staff reviews. */
@SuppressWarnings("deprecation") // Spigot/Folia both supply this cancellable chat bridge; no Player state is read off-owner.
public final class CaseMenuController implements Listener, AutoCloseable {
    public static final String FILE = "modules/moderation/case-menu.yml";
    public static final String VISIT_PERMISSION = "essentialsdx.cases.teleport";
    private static final String CONFIG = "modules/moderation/config.yml", CASES = "modules/moderation/cases.yml";
    private static final Map<String, Integer> NAV = Map.of("overview", 4, "filter", 47, "previous", 45, "back", 48, "close", 49, "next", 53);
    private final ConfigurationManager configs;
    private final ModerationRepository repository;
    private final PlatformScheduler scheduler;
    private final MessageService messages;
    private final TeleportCoordinator teleports;
    private final RegionProviderRegistry regions;
    private final UserStateService users;
    private final PlayerProfileRepository profiles;
    private final RegionalBackend regional;
    private final Map<UUID, Object> pending = new ConcurrentHashMap<>();
    private final Semaphore readers = new Semaphore(64), inputs = new Semaphore(64);
    // Key identity is supplied by the async event. Do not query UUIDs/permissions/inventories there.
    private final Map<PlayerKey, Input> prompts = new ConcurrentHashMap<>();
    private volatile boolean closed;

    public record NamedCase(CaseRecord record, String subjectName) { }

    /** The background guard reads only local session, lifecycle and configuration state. */
    public record RegionalActor(UUID id, String name, Object session, BooleanSupplier current) { }

    public interface RegionalBackend {
        default void activate(Player player) { }
        default boolean owns(UUID player) { return true; }
        Object activeSession(UUID player);
        CompletableFuture<CasePage<NamedCase>> page(RegionalActor actor, String status, int page, int size);
        CompletableFuture<Optional<NamedCase>> find(RegionalActor actor, UUID id);
        CompletableFuture<CasePage<CaseRecord.Event>> events(RegionalActor actor, UUID id, int page, int size);
        CompletableFuture<CaseRecord> update(RegionalActor actor, UUID id, String action, String detail, int expectedRevision);

        /** Invoked on the viewer's owner. The supplied guard also runs there. */
        CompletableFuture<Boolean> visit(Player viewer, CaseRecord record, BooleanSupplier current);
    }

    public CaseMenuController(ConfigurationManager configs, ModerationRepository repository,
                              PlatformScheduler scheduler, MessageService messages, TeleportCoordinator teleports,
                              RegionProviderRegistry regions, UserStateService users, PlayerProfileRepository profiles) {
        this(configs, repository, scheduler, messages, teleports, regions, users, profiles, null);
    }

    public CaseMenuController(ConfigurationManager configs, PlatformScheduler scheduler, MessageService messages,
                              UserStateService users, RegionalBackend regional) {
        this(configs, null, scheduler, messages, null, null, users, null, Objects.requireNonNull(regional));
    }

    private CaseMenuController(ConfigurationManager configs, ModerationRepository repository,
                               PlatformScheduler scheduler, MessageService messages, TeleportCoordinator teleports,
                               RegionProviderRegistry regions, UserStateService users, PlayerProfileRepository profiles,
                               RegionalBackend regional) {
        this.configs = configs; this.repository = repository; this.scheduler = scheduler; this.messages = messages;
        this.teleports = teleports; this.regions = regions; this.users = users; this.profiles = profiles;
        this.regional = regional;
    }
    public boolean enabled() { return !closed && configs.file(FILE).getBoolean("enabled", true); }
    private boolean allowed(Player player, boolean manage) {
        return enabled() && player.isOnline() && configs.file(CONFIG).getBoolean("enabled", true)
                && configs.file(CONFIG).getBoolean("commands.cases", true) && configs.file(CASES).getBoolean("enabled", true)
                && player.hasPermission("essentialsdx.command.cases")
                && (!manage || player.hasPermission("essentialsdx.cases.manage"));
    }
    private Admission admit(Player player) {
        UUID id = player.getUniqueId();
        if (regional == null) return new Admission(id, null, 0);
        Object session = regional.activeSession(id);
        return session == null ? null : new Admission(id, session, configs.revision());
    }

    private boolean matches(Admission admission) {
        return !closed && (regional == null || admission.configRevision() == configs.revision()
                && admission.session().equals(regional.activeSession(admission.id())));
    }

    private boolean allowed(Player player, Admission admission, boolean manage) {
        return admission != null && admission.id().equals(player.getUniqueId()) && matches(admission)
                && allowed(player, manage) && (regional == null
                || Bukkit.getPlayer(admission.id()) == player && regional.owns(admission.id()));
    }

    public void open(Player player) { open(player, "OPEN", 0); }

    public void open(Player player, String status, int page) {
        if (regional != null && allowed(player, false)) regional.activate(player);
        open(player, status, page, admit(player));
    }

    private void open(Player player, String status, int page, Admission admission) {
        Input previous = prompts.get(new PlayerKey(player));
        if (previous != null && (regional == null || previous.admission().equals(admission)))
            removePrompt(player, previous);
        if (!Set.of("OPEN", "CLOSED", "ALL").contains(status) || page < 0 || page == Integer.MAX_VALUE) {
            tell(player, "<aqua>Use /cases gui [page] [open|closed|all].</aqua>"); return;
        }
        Layout layout = layout(); var slots = layout.content();
        request(player, admission, false, actor -> regional == null
                ? repository.casePage(status, page, slots.size()).thenApply(this::namePage)
                : regional.page(actor, status, page, slots.size()), result -> {
            var values = Map.<String, Object>of("filter", status, "page", result.page() + 1, "pages", result.pages(), "total", result.total());
            Session menu = session(admission, "title", "<body>Rᴇᴘᴏʀᴛ Iɴʙᴏx</body> <aqua>· <filter></aqua>", values, layout);
            overview(menu, values);
            boolean heads = layout.file().getBoolean("player-heads", true);
            boolean visiting = visitAllowed(player);
            var skinSlots = new LinkedHashMap<UUID, List<Integer>>();
            for (int index = 0; index < result.entries().size(); index++) {
                NamedCase named = result.entries().get(index);
                CaseRecord record = named.record();
                int slot = slots.get(index);
                boolean open = record.status().equals("OPEN");
                String key = open ? "case-open" : "case-closed";
                var entry = values(named);
                entry.put("left_click", visiting ? "Left click · Visit player" : "Left click · Read report");
                card(menu, slot, key, open ? Material.LIME_CONCRETE : Material.GRAY_CONCRETE,
                        "<body><bold><subject_name></bold></body> <muted>#<short_id></muted>",
                        List.of("<aqua><status></aqua> <muted>· <date></muted>",
                                "<muted>Reporter: <body><reporter></body></muted>", "<muted>Assigned: <body><assignee></body></muted>",
                                "", "<muted><summary></muted>", "", "<lime><left_click></lime>", "<aqua>Right click · Read report</aqua>"),
                        entry, heads);
                menu.actions.put(slot, p -> {
                    if (visiting && visitAllowed(p)) visit(p, menu, record, status, result.page());
                    else inspect(p, record.id(), status, result.page(), admission);
                });
                menu.rightActions.put(slot, p -> inspect(p, record.id(), status, result.page(), admission));
                menu.secondary.put(slot, "Read report · " + entry.get("subject_name"));
                if (heads && layout.file().getString(key + "-texture", "").isBlank())
                    skinSlots.computeIfAbsent(record.targetId(), ignored -> new ArrayList<>()).add(slot);
            }
            if (result.entries().isEmpty()) card(menu, slots.get(0), "empty", Material.LIGHT_GRAY_DYE,
                    "<body>Nᴏ Cᴀsᴇs</body>", List.of("<muted>No cases match this filter.</muted>", "<muted>Change the filter or use /report.</muted>"), values);
            if (result.page() > 0) nav(menu, "previous", p -> open(p, status, result.page() - 1, admission));
            if (result.hasNext()) nav(menu, "next", p -> open(p, status, result.page() + 1, admission));
            nav(menu, "filter", p -> open(p, status.equals("OPEN") ? "CLOSED" : status.equals("CLOSED") ? "ALL" : "OPEN", 0, admission));
            show(player, menu);
            skinSlots.forEach((subject, cards) -> useOnlineSkin(player, menu, subject, cards));
        });
    }

    private boolean visitAllowed(Player player) {
        return allowed(player, false) && configs.file(FILE).getBoolean("visit-enabled", true)
                && player.hasPermission(VISIT_PERMISSION);
    }

    /** Use a cached online skin only, on the subject's owner. A generic head needs no lookup. */
    private void useOnlineSkin(Player viewer, Session menu, UUID subject, List<Integer> slots) {
        Player target = Bukkit.getPlayer(subject);
        if (!visible(viewer, subject, target)) return;
        Object targetSession = regional == null ? null : regional.activeSession(subject);
        if (regional != null && targetSession == null) return;
        scheduler.runEntity(target, () -> {
            if (!target.isOnline() || regional != null
                    && (!targetSession.equals(regional.activeSession(subject)) || !regional.owns(subject))) return;
            var profile = target.getPlayerProfile().clone();
            if (profile.getTextures().getSkin() == null) return;
            scheduler.runEntity(viewer, () -> {
                if (!current(viewer, menu) || !visible(viewer, subject, target)
                        || regional != null && !targetSession.equals(regional.activeSession(subject))) return;
                for (int slot : slots) {
                    ItemStack item = menu.inventory.getItem(slot);
                    if (item != null && item.getItemMeta() instanceof SkullMeta skull) {
                        skull.setOwnerProfile(profile);
                        item.setItemMeta(skull);
                        menu.inventory.setItem(slot, item);
                    }
                }
            }, () -> { });
        }, () -> { });
    }

    private boolean visible(Player viewer, UUID subject, Player target) {
        return target != null && Bukkit.getPlayer(subject) == target && viewer.canSee(target)
                && (!users.vanishProtected(subject) || viewer.hasPermission("essentialsdx.vanish.see"));
    }

    private boolean current(Player viewer, Session menu) {
        return allowed(viewer, menu.admission, false) && MenuPresentation.currentInventory(messages, viewer) == menu.inventory;
    }

    private void visit(Player viewer, Session menu, CaseRecord record, String filter, int page) {
        UUID subject = record.targetId();
        Player target = Bukkit.getPlayer(subject);
        Runnable unavailable = () -> {
            if (!current(viewer, menu)) return;
            tell(viewer, "<orange>Player unavailable for a visit.</orange> <muted>You can still read the report.</muted>");
            inspect(viewer, record.id(), filter, page, menu.admission);
        };
        if (viewer == target || !visible(viewer, subject, target)) { unavailable.run(); return; }
        if (regional != null) {
            regional.visit(viewer, record, () -> current(viewer, menu) && visitAllowed(viewer)
                    && visible(viewer, subject, target)).whenComplete((success, failure) ->
                    scheduler.runEntity(viewer, () -> {
                        if (failure == null && Boolean.TRUE.equals(success)) {
                            if (configs.file("modules/antiabuse/config.yml").getBoolean("staff-abuse-log", true))
                                Bukkit.getLogger().info("[EssentialsDX StaffAudit] " + menu.admission.id()
                                        + ": visited report case " + record.id());
                            if (current(viewer, menu)) MenuPresentation.close(messages, viewer);
                        } else unavailable.run();
                    }, () -> { }));
            return;
        }
        Runnable retired = () -> scheduler.runEntity(viewer, unavailable, () -> { });
        scheduler.runEntity(target, () -> {
            if (!target.isOnline()) { retired.run(); return; }
            var provider = regions.active();
            final StoredLocation destination;
            try { destination = StoredLocation.from(target.getLocation(), provider.currentRegion(target), null); }
            catch (RuntimeException unavailableTarget) { retired.run(); return; }
            scheduler.runEntity(viewer, () -> {
                if (!current(viewer, menu)) return;
                if (!visitAllowed(viewer) || !visible(viewer, subject, target)
                        || regions.active() != provider || !provider.isLocal(destination)) { unavailable.run(); return; }
                teleports.requestImmediateLocal(viewer, destination, "case-visit", () -> current(viewer, menu)
                        && visitAllowed(viewer) && visible(viewer, subject, target) && regions.active() == provider
                        && provider.isLocal(destination)).whenComplete((success, failure) -> scheduler.runEntity(viewer, () -> {
                    if (Boolean.TRUE.equals(success) && failure == null) {
                        if (configs.file("modules/antiabuse/config.yml").getBoolean("staff-abuse-log", true))
                            Bukkit.getLogger().info("[EssentialsDX StaffAudit] " + viewer.getName() + ": visited report case " + record.id());
                        if (current(viewer, menu)) MenuPresentation.close(messages, viewer);
                    } else unavailable.run();
                }, () -> { }));
            }, () -> { });
        }, retired);
    }
    private void inspect(Player player, UUID id, String filter, int page, Admission admission) {
        request(player, admission, false, actor -> regional == null
                ? repository.caseById(id).thenApply(found -> found.map(this::nameCase))
                : regional.find(actor, id), found -> {
            if (found.isEmpty()) { MenuPresentation.close(messages, player); tell(player, "<aqua>Case not found. Reopen the desk.</aqua>"); return; }
            NamedCase named = found.get();
            CaseRecord record = named.record(); var values = values(named);
            Session menu = session(admission, "detail-title", "<body>Cᴀsᴇ #<short_id></body> <orange>· <status></orange>", values);
            var controls = detailSlots(menu);
            card(menu, controls.get("identity"), "identity", Material.NAME_TAG, "<body>Cᴀsᴇ Iᴅᴇɴᴛɪᴛʏ</body>",
                    List.of("<muted>ID: <body><id></body></muted>", "<muted>Subject: <body><subject_name></body></muted>",
                            "<muted>Subject UUID: <body><subject></body></muted>",
                            "<muted>Reporter: <body><reporter></body></muted>", "<muted>Assigned: <body><assignee></body></muted>",
                            "<muted>Created UTC: <body><date></body></muted>", "<muted>Updated UTC: <body><updated></body></muted>",
                            "<muted>Revision: <body><revision></body></muted>"), values);
            textCard(menu, controls.get("reason"), "reason", Material.WRITABLE_BOOK, "Rᴇᴘᴏʀᴛ", record.reason(), record, filter, page);
            textCard(menu, controls.get("evidence"), "evidence", Material.SPYGLASS, "Eᴠɪᴅᴇɴᴄᴇ", absent(record.evidence()), record, filter, page);
            textCard(menu, controls.get("appeal"), "appeal", Material.PAPER, "Aᴘᴘᴇᴀʟ", absent(record.appeal()), record, filter, page);
            card(menu, controls.get("audit"), "audit", Material.CLOCK, "<aqua>Aᴜᴅɪᴛ Tʀᴀɪʟ</aqua>",
                    List.of("<muted>Every revision remains recorded.</muted>", "<lime>Click to browse all audit pages</lime>"), values);
            menu.actions.put(controls.get("audit"), p -> audit(p, record, filter, page, 0, admission));
            boolean canManage = allowed(player, admission, true);
            for (String action : List.of("ASSIGN", "NOTE", "EVIDENCE", "APPEAL", record.status().equals("OPEN") ? "CLOSE" : "REOPEN")) {
                String key = action.toLowerCase(Locale.ROOT);
                if (!configs.file(FILE).getBoolean("actions." + key, true)) continue;
                int slot = controls.get(key.equals("close") || key.equals("reopen") ? "resolve" : "edit-" + key);
                card(menu, slot, "action-" + key, key.equals("close") ? Material.RED_DYE : Material.ORANGE_DYE,
                        "<aqua><action></aqua>", canManage ? List.of("<muted>A review opens before saving.</muted>",
                                "<muted>Previous details remain audited.</muted>", "<lime>Click to continue</lime>")
                                : List.of("<muted>Read-only access.</muted>", "<muted>Requires essentialsdx.cases.manage</muted>"), Map.of("action", key, "id", record.id()));
                if (canManage) menu.actions.put(slot, p -> {
                    if (!actionAllowed(p, action, admission)) { denied(p); return; }
                    if (action.equals("ASSIGN")) review(p, record, action, p.getUniqueId().toString(), filter, page, admission);
                    else if (regional != null) regionalPrompt(p, menu, record, action, filter, page);
                    else prompt(p, record, action, filter, page, admission);
                });
            }
            nav(menu, "back", p -> open(p, filter, page, admission)); show(player, menu);
        });
    }
    private void textCard(Session menu, int slot, String key, Material material, String label, String text,
                          CaseRecord record, String filter, int page) {
        card(menu, slot, key, material, "<body><label></body>",
                List.of("<muted><summary></muted>", "", "<lime>Click to read complete text</lime>"), Map.of("label", label, "summary", preview(text)));
        menu.actions.put(slot, p -> read(p, label, text, 0, menu.admission,
                next -> inspect(next, record.id(), filter, page, menu.admission)));
    }
    private void read(Player player, String label, String text, int requested, Admission admission, Consumer<Player> back) {
        if (!allowed(player, admission, false)) { denied(player); return; }
        List<String> lines = wrapped(text); int pages = Math.max(1, (lines.size() + 7) / 8), page = Math.max(0, Math.min(requested, pages - 1));
        Session menu = session(admission, "text-title", "<body><label></body> <orange>· <page>/<pages></orange>",
                Map.of("label", label, "page", page + 1, "pages", pages));
        var item = MenuItems.configured(menu.layout.file(), "full-text", Material.WRITABLE_BOOK, "<body><label></body>",
                List.of(), messages, Map.of("label", label));
        var meta = item.getItemMeta(); var lore = new ArrayList<String>();
        for (String line : lines.subList(page * 8, Math.min(lines.size(), page * 8 + 8)))
            lore.add(messages.menuLegacy("<body><line></body>", Map.of("line", line)));
        lore.add(messages.menuLegacy("<muted>Page <page>/<pages> · text is not fetched as a URL.</muted>", Map.of("page", page + 1, "pages", pages)));
        meta.setLore(lore); item.setItemMeta(meta); menu.inventory.setItem(textSlot(menu), item);
        if (page > 0) nav(menu, "previous", p -> read(p, label, text, page - 1, admission, back));
        if (page + 1 < pages) nav(menu, "next", p -> read(p, label, text, page + 1, admission, back));
        nav(menu, "back", back); show(player, menu);
    }
    private void audit(Player player, CaseRecord record, String filter, int parentPage, int requested, Admission admission) {
        Layout layout = layout(); var slots = layout.content();
        request(player, admission, false, actor -> regional == null
                ? repository.caseEventPage(record.id(), requested, slots.size())
                : regional.events(actor, record.id(), requested, slots.size()), result -> {
            Session menu = session(admission, "audit-title", "<body>Cᴀsᴇ Aᴜᴅɪᴛ</body> <orange>· <page>/<pages></orange>",
                    Map.of("page", result.page() + 1, "pages", result.pages(), "id", record.id()), layout);
            overview(menu, Map.of("filter", "AUDIT", "page", result.page() + 1, "pages", result.pages(), "total", result.total()));
            for (int index = 0; index < result.entries().size(); index++) {
                var event = result.entries().get(index);
                card(menu, slots.get(index), "event", Material.PAPER, "<aqua>#<sequence> · <action></aqua>",
                        List.of("<muted>Staff: <body><staff></body></muted>", "<muted>UTC: <body><date></body></muted>",
                                "", "<muted><summary></muted>", "", "<lime>Click to read the full audit detail</lime>"),
                        Map.of("sequence", event.sequence(), "action", event.action(), "staff", event.actorName(),
                                "date", Instant.ofEpochMilli(event.createdAt()).toString(), "summary", preview(event.detail())));
                menu.actions.put(slots.get(index), p -> read(p, "Aᴜᴅɪᴛ #" + event.sequence(), event.detail(), 0, admission,
                        next -> audit(next, record, filter, parentPage, result.page(), admission)));
            }
            if (result.page() > 0) nav(menu, "previous", p -> audit(p, record, filter, parentPage, result.page() - 1, admission));
            if (result.hasNext()) nav(menu, "next", p -> audit(p, record, filter, parentPage, result.page() + 1, admission));
            nav(menu, "back", p -> inspect(p, record.id(), filter, parentPage, admission)); show(player, menu);
        });
    }
    private boolean actionAllowed(Player player, String action, Admission admission) {
        return allowed(player, admission, true)
                && configs.file(FILE).getBoolean("actions." + action.toLowerCase(Locale.ROOT), true);
    }
    private void regionalPrompt(Player player, Session source, CaseRecord record, String action, String filter, int page) {
        Admission admission = source.admission;
        if (!current(player, source) || !actionAllowed(player, action, admission)) { denied(player); return; }
        String field = switch (action) {
            case "EVIDENCE" -> "Evidence reference";
            case "APPEAL" -> "Appeal reference";
            case "CLOSE", "REOPEN" -> "Audit reason";
            default -> "Audit note";
        };
        var file = source.layout.file();
        String title = messages.menuLegacy(file.getString("input-title", "<aqua>Cᴀsᴇ Iɴᴘᴜᴛ</aqua>"), Map.of());
        if (MenuPresentation.prompt(messages, player, title, field, "Review change", inputLimit(action), text -> {
            if (!current(player, source)) return;
            submitInput(player, record, action, text, filter, page, admission);
        })) {
            // The dialog's Back button restores this same case detail inventory.
            // The renderer rejects callbacks from an older presentation session.
            source.consumed = false;
            return;
        }
        // An inventory screen cannot own chat sent after a worker handoff.
        MenuPresentation.close(messages, player);
        String command = "/cases " + action.toLowerCase(Locale.ROOT) + " " + record.id();
        tell(player, "<aqua><click:suggest_command:'" + command + " '>Click to fill the case command</click></aqua>"
                + "<newline><muted><command> <hint><newline>"
                + "Use a reference or audit note. The server or proxy may log commands.</muted>",
                Map.of("command", command, "hint", "<text>"));
    }
    private void prompt(Player player, CaseRecord record, String action, String filter, int page, Admission admission) {
        if (!actionAllowed(player, action, admission)) { denied(player); return; }
        cancelPrompt(player);
        if (!inputs.tryAcquire()) { tell(player, "<aqua>Case input is busy. Reopen the case and try again.</aqua>"); return; }
        var input = new Input(record, action, filter, page, admission,
                System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(60), new java.util.concurrent.atomic.AtomicBoolean());
        try {
            prompts.put(new PlayerKey(player), input); MenuPresentation.close(messages, player);
            tell(player, "<aqua>Case input · <action></aqua><newline><muted>Type the reference or audit note in chat within 60 seconds; type cancel to stop. Do not enter passwords or secrets.</muted>", Map.of("action", action));
            scheduler.runLaterEntity(player, () -> {
                if (removePrompt(player, input) && allowed(player, admission, true))
                    tell(player, "<orange>Case input expired. Nothing changed.</orange>");
            }, () -> removePrompt(player, input), 1200L);
        } catch (RuntimeException rejected) { removePrompt(player, input); }
    }
    @EventHandler(priority = EventPriority.LOWEST)
    public void onChat(AsyncPlayerChatEvent event) {
        Player identity = event.getPlayer(); Input input = prompts.get(new PlayerKey(identity));
        if (input == null) return;
        event.setCancelled(true);
        if (!input.claimed().compareAndSet(false, true)) return;
        String text = event.getMessage();
        try { scheduler.runEntity(identity, () -> {
            if (!removePrompt(identity, input)) return; // Quit/cancel/new navigation wins over a queued chat reply.
            if (System.nanoTime() > input.expires()) {
                tell(identity, "<muted>Case input cancelled. Nothing changed.</muted>"); return;
            }
            submitInput(identity, input.record(), input.action(), text, input.filter(), input.page(), input.admission());
        }, () -> removePrompt(identity, input)); }
        catch (RuntimeException rejected) { removePrompt(identity, input); }
    }
    private void submitInput(Player player, CaseRecord record, String action, String text,
                             String filter, int page, Admission admission) {
        if (!actionAllowed(player, action, admission)) { denied(player); return; }
        String stripped = text.strip();
        if (regional == null && stripped.equalsIgnoreCase("cancel")) {
            tell(player, "<muted>Case input cancelled. Nothing changed.</muted>");
            return;
        }
        if (stripped.isEmpty() || text.length() > inputLimit(action) || text.codePoints().anyMatch(Character::isISOControl)
                || Set.of("CLOSE", "REOPEN").contains(action) && stripped.length() < 8) {
            tell(player, "<orange>Use a nonempty reference or note within the limit. Close and reopen reasons need at least 8 characters.</orange>");
            return;
        }
        review(player, record, action, stripped, filter, page, admission);
    }
    private static int inputLimit(String action) { return action.equals("EVIDENCE") ? 2000 : 1000; }

    private void review(Player player, CaseRecord record, String action, String text, String filter, int page, Admission admission) {
        if (!actionAllowed(player, action, admission)) { denied(player); return; }
        Session menu = session(admission, "review-title", "<aqua>Rᴇᴠɪᴇᴡ Cᴀsᴇ Cʜᴀɴɢᴇ</aqua>", Map.of());
        var controls = MenuSlots.controls(menu.layout.file(), menu.layout.size(), Map.of("confirm", 51, "cancel", 47, "review", 22),
                Set.of(menu.layout.nav().get("close")));
        card(menu, controls.get("review"), "review", Material.WRITABLE_BOOK, "<body><action> · #<short_id></body>",
                List.of("<muted>Reviewed revision: <body><revision></body></muted>", "", "<body><summary></body>",
                        "", "<muted>All previous details remain audited.</muted>", "<muted>Case closure does not revoke a punishment.</muted>",
                        "<aqua>Read the complete change before confirming.</aqua>"),
                Map.of("action", action, "short_id", shortId(record), "revision", record.revision(), "summary", preview(text)));
        menu.actions.put(controls.get("review"), p -> read(p, "Pʀᴏᴘᴏsᴇᴅ Cʜᴀɴɢᴇ", text, 0, admission,
                next -> review(next, record, action, text, filter, page, admission)));
        card(menu, controls.get("confirm"), "confirm", Material.LIME_DYE, "<lime>Cᴏɴꜰɪʀᴍ & Sᴀᴠᴇ</lime>",
                List.of("<muted>One durable, audited change.</muted>", "<muted>A changed case will reject this review.</muted>"), Map.of());
        menu.actions.put(controls.get("confirm"), p -> {
            if (!actionAllowed(p, action, admission)) { denied(p); return; }
            request(p, admission, true, actor -> regional == null
                    ? repository.updateCase(record.id(), actor.id(), actor.name(), action, text, record.revision())
                    : regional.update(actor, record.id(), action, text, record.revision()), saved -> {
                tell(p, "<lime>Case change saved and audited.</lime> <muted>Revision <revision>.</muted>", Map.of("revision", saved.revision()));
                inspect(p, record.id(), filter, page, admission);
            });
        });
        card(menu, controls.get("cancel"), "cancel", Material.RED_DYE, "<red>Cᴀɴᴄᴇʟ</red>", List.of("<muted>Return without saving.</muted>"), Map.of());
        menu.actions.put(controls.get("cancel"), p -> inspect(p, record.id(), filter, page, admission)); show(player, menu);
    }
    private <T> void request(Player player, Admission admission, boolean manage,
                             Function<RegionalActor, CompletableFuture<T>> work, Consumer<T> success) {
        if (!allowed(player, admission, manage)) { denied(player); return; }
        long sampled = System.nanoTime();
        RegionalActor actor = new RegionalActor(admission.id(), player.getName(), admission.session(),
                () -> matches(admission) && (!manage || System.nanoTime() - sampled < TimeUnit.SECONDS.toNanos(1)));
        Object token = new Object();
        if (!readers.tryAcquire()) { tell(player, "<aqua>Case desk is busy. Try again shortly.</aqua>"); return; }
        if (pending.putIfAbsent(actor.id(), token) != null) { readers.release(); tell(player, "<muted>A case request is already processing.</muted>"); return; }
        try {
            Session loading = session(admission, "loading-title", "<muted>Lᴏᴀᴅɪɴɢ Cᴀsᴇ Dᴇsᴋ…</muted>", Map.of());
            show(player, loading);
            work.apply(actor).whenComplete((result, failure) -> {
                pending.remove(actor.id(), token); readers.release();
                scheduler.runEntity(player, () -> {
                    if (!player.isOnline() || MenuPresentation.currentInventory(messages, player) != loading.inventory) return;
                    if (!allowed(player, admission, manage)) { MenuPresentation.close(messages, player); denied(player); return; }
                    if (failure == null) success.accept(result);
                    else {
                        MenuPresentation.close(messages, player); Throwable cause = failure instanceof java.util.concurrent.CompletionException ? failure.getCause() : failure;
                        tell(player, "<red>Case request was not confirmed.</red><newline><muted><problem></muted>", Map.of("problem",
                                cause instanceof ModerationDeniedException ? cause.getMessage() : "Review case storage before retrying; the outcome may already be saved."));
                        if (!(cause instanceof ModerationDeniedException)) {
                            var logger = java.util.logging.Logger.getLogger("EssentialsDX");
                            if (regional == null) logger.log(java.util.logging.Level.SEVERE,
                                    "Case menu storage failure; do not blindly replay the change", cause);
                            else logger.warning("Regional case menu request could not be confirmed ("
                                    + cause.getClass().getSimpleName() + ")");
                        }
                    }
                }, () -> { });
            });
        } catch (RuntimeException failure) {
            pending.remove(actor.id(), token); readers.release(); MenuPresentation.close(messages, player);
            tell(player, "<aqua>Case request could not start. Nothing was confirmed; review storage before retrying.</aqua>");
        }
    }
    private Layout layout() {
        var file = configs.file(FILE); int size = Math.max(36, Math.min(54, file.getInt("size", 54))); size -= size % 9;
        var nav = MenuSlots.controls(file, size, NAV);
        var content = MenuSlots.content(file.getIntegerList("content-slots"), size, Set.copyOf(nav.values()));
        return new Layout(file, size, nav, List.copyOf(content.subList(0, Math.min(20, content.size()))));
    }
    private Map<String, Integer> detailSlots(Session menu) {
        var occupied = new HashSet<>(menu.layout.nav().values()); var slots = new LinkedHashMap<String, Integer>();
        for (var entry : Map.ofEntries(Map.entry("identity", 10), Map.entry("reason", 12), Map.entry("evidence", 14), Map.entry("appeal", 16),
                Map.entry("audit", 22), Map.entry("edit-assign", 28), Map.entry("edit-note", 29), Map.entry("edit-evidence", 30),
                Map.entry("edit-appeal", 32), Map.entry("resolve", 34)).entrySet().stream().sorted(Map.Entry.comparingByKey()).toList())
            slots.put(entry.getKey(), MenuSlots.claim(menu.layout.file().getInt(entry.getKey() + "-slot", entry.getValue()), menu.layout.size(), occupied));
        return Map.copyOf(slots);
    }
    private int textSlot(Session menu) { return MenuSlots.claim(menu.layout.file().getInt("text-slot", 22), menu.layout.size(), new HashSet<>(menu.layout.nav().values())); }
    private Session session(Admission admission, String title, String fallback, Map<String, ?> values) {
        return session(admission, title, fallback, values, layout());
    }
    private Session session(Admission admission, String title, String fallback, Map<String, ?> values, Layout layout) {
        var session = new Session(admission, layout);
        session.inventory = MenuPresentation.create(messages, session, layout.size(), messages.menuLegacy(layout.file().getString(title, fallback), values), "cases-" + title.replace("-title", ""));
        var filler = MenuItems.configured(layout.file(), "filler", Material.BLACK_STAINED_GLASS_PANE, " ", List.of(), messages, Map.of());
        for (int slot = 0; layout.file().getBoolean("fill-unused-slots", false) && slot < layout.size(); slot++) session.inventory.setItem(slot, filler);
        nav(session, "close", viewer -> MenuPresentation.close(messages, viewer)); return session;
    }
    private void overview(Session session, Map<String, ?> values) { card(session, session.layout.nav().get("overview"), "overview", Material.COMPASS,
            "<aqua>Rᴇᴘᴏʀᴛ Iɴʙᴏx · <filter></aqua>", List.of("<muted>Records: <body><total></body></muted>", "<muted>Page <page>/<pages></muted>", "<muted>Reports are allegations, not punishments.</muted>"), values); }
    private void card(Session session, int slot, String key, Material fallback, String name, List<String> lore, Map<String, ?> values) {
        card(session, slot, key, fallback, name, lore, values, false);
    }
    private void card(Session session, int slot, String key, Material fallback, String name, List<String> lore,
                      Map<String, ?> values, boolean forceHead) {
        var item = MenuItems.configured(session.layout.file(), key, fallback, name, lore, messages, values);
        if (forceHead && item.getType() != Material.PLAYER_HEAD) item.setType(Material.PLAYER_HEAD);
        if (values.containsKey("summary")) {
            var templates = session.layout.file().isList(key + "-lore") ? session.layout.file().getStringList(key + "-lore") : lore;
            var rendered = new ArrayList<String>();
            for (String template : templates) {
                if (template.contains("<summary>")) for (String line : wrapped(String.valueOf(values.get("summary")))) {
                    var arguments = new HashMap<String, Object>(values); arguments.put("summary", line);
                    rendered.add(messages.menuLegacy(template, arguments));
                } else rendered.add(messages.menuLegacy(template, values));
            }
            var meta = item.getItemMeta(); meta.setLore(rendered); item.setItemMeta(meta);
        }
        session.inventory.setItem(slot, item);
    }
    private void nav(Session session, String key, Consumer<Player> action) {
        card(session, session.layout.nav().get(key), key, key.equals("close") ? Material.BARRIER : key.equals("filter") ? Material.HOPPER : Material.ARROW,
                "<body><control></body>", List.of(), Map.of("control", key)); session.actions.put(session.layout.nav().get(key), action);
    }
    private void show(Player player, Session menu) {
        MenuPresentation.open(messages, player, menu.inventory, menu.actions.keySet(), menu.secondary,
                (slot, click) -> select(player, menu, slot, click));
        messages.sound(player, "menu-open", 0.35f, 1.15f);
    }
    private void denied(Player player) { messages.send(player, "error.no-permission"); }
    private void tell(Player player, String text) { tell(player, text, Map.of()); }
    private void tell(Player player, String text, Map<String, ?> values) { messages.sendRaw(player, text, values); }
    private static String absent(String value) { return value.isBlank() ? "Not supplied" : value; }
    private static String shortId(CaseRecord record) { return record.id().toString().substring(0, 8); }
    private static String preview(String text) { int count = text.codePointCount(0, text.length()); return count <= 85 ? text : text.substring(0, text.offsetByCodePoints(0, 84)) + "…"; }
    private NamedCase nameCase(CaseRecord record) {
        return new NamedCase(record, profiles.find(record.targetId()).map(PlayerProfileRepository.Profile::name).orElse(""));
    }
    private CasePage<NamedCase> namePage(CasePage<CaseRecord> page) {
        return new CasePage<>(page.entries().stream().map(this::nameCase).toList(), page.total(), page.page(), page.pageSize());
    }
    private Map<String, Object> values(NamedCase named) {
        CaseRecord record = named.record();
        String name = named.subjectName();
        return new HashMap<>(Map.ofEntries(Map.entry("id", record.id()), Map.entry("short_id", shortId(record)),
                Map.entry("status", record.status()), Map.entry("subject", record.targetId()), Map.entry("reporter", record.reporterName()),
                Map.entry("subject_name", name == null || name.isBlank() ? record.targetId().toString() : name),
                Map.entry("assignee", record.assignee().isBlank() ? "Unassigned" : record.assignee()),
                Map.entry("summary", preview(record.reason())), Map.entry("date", Instant.ofEpochMilli(record.createdAt())),
                Map.entry("updated", Instant.ofEpochMilli(record.updatedAt())), Map.entry("revision", record.revision())));
    }
    static List<String> wrapped(String text) {
        var lines = new ArrayList<String>(); StringBuilder line = new StringBuilder();
        for (String word : text.split("\\s+")) {
            if (line.length() > 0 && line.length() + word.length() + 1 > 42) { lines.add(line.toString()); line.setLength(0); }
            while (word.length() > 42) { if (line.length() > 0) { lines.add(line.toString()); line.setLength(0); }
                int cut = Character.isHighSurrogate(word.charAt(41)) ? 43 : 42;
                lines.add(word.substring(0, cut)); word = word.substring(cut); }
            if (!word.isEmpty()) { if (line.length() > 0) line.append(' '); line.append(word); }
        }
        if (line.length() > 0) lines.add(line.toString()); return lines.isEmpty() ? List.of("Not supplied") : List.copyOf(lines);
    }
    @EventHandler(ignoreCancelled = true)
    public void onClick(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof Session menu)) return;
        boolean previouslyCancelled = event.isCancelled();
        event.setCancelled(true);
        if (!previouslyCancelled && event.getWhoClicked() instanceof Player player)
            select(player, menu, event.getRawSlot(), event.getClick());
    }

    private void select(Player player, Session menu, int slot, org.bukkit.event.inventory.ClickType click) {
        if (!allowed(player, menu.admission, false) || slot < 0 || slot >= menu.inventory.getSize() || menu.consumed) return;
        var action = switch (click) {
            case LEFT -> menu.actions.get(slot);
            case RIGHT -> menu.rightActions.get(slot);
            default -> null;
        };
        if (action == null) return;
        menu.consumed = true;
        MenuTransitions.nextTick(messages, scheduler, player, menu.inventory, () -> {
            if (allowed(player, menu.admission, false)) action.accept(player);
            else { MenuPresentation.close(messages, player); denied(player); }
        });
    }
    @EventHandler(ignoreCancelled = true)
    public void onDrag(InventoryDragEvent event) { if (event.getView().getTopInventory().getHolder() instanceof Session) event.setCancelled(true); }
    @EventHandler public void onQuit(PlayerQuitEvent event) { cancelPrompt(event.getPlayer()); }

    /** A freeze retires requests on a Regional worker. Regional inputs never consume chat. */
    public void retire(UUID player) {
        pending.remove(player);
    }

    private void cancelPrompt(Player player) { if (prompts.remove(new PlayerKey(player)) != null) inputs.release(); }
    private boolean removePrompt(Player player, Input input) { if (!prompts.remove(new PlayerKey(player), input)) return false; inputs.release(); return true; }
    @Override public void close() { closed = true; pending.clear(); prompts.clear(); }
    private record Admission(UUID id, Object session, long configRevision) { }
    private record Input(CaseRecord record, String action, String filter, int page, Admission admission,
                         long expires, java.util.concurrent.atomic.AtomicBoolean claimed) { }
    private record Layout(org.bukkit.configuration.file.YamlConfiguration file, int size, Map<String, Integer> nav, List<Integer> content) { }
    /** Never dispatch CraftPlayer.equals/hashCode (which may read entity metadata) from async chat. */
    private static final class PlayerKey {
        final Player player;
        PlayerKey(Player player) { this.player = player; }
        @Override public int hashCode() { return System.identityHashCode(player); }
        @Override public boolean equals(Object other) { return other instanceof PlayerKey key && key.player == player; }
    }
    private static final class Session implements InventoryHolder {
        final Admission admission; final Layout layout;
        final Map<Integer, Consumer<Player>> actions = new HashMap<>(), rightActions = new HashMap<>();
        final Map<Integer, String> secondary = new HashMap<>();
        Inventory inventory; boolean consumed;
        Session(Admission admission, Layout layout) { this.admission = admission; this.layout = layout; }
        @Override public Inventory getInventory() { return inventory; }
    }
}
