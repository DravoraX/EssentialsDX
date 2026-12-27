package com.dravorax.essentialsdx.menu;

import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.moderation.DurationParser;
import com.dravorax.essentialsdx.moderation.PunishmentService;
import com.dravorax.essentialsdx.moderation.PunishmentType;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.profile.PlayerProfile;

/** Progressive disclosure flow: player/category -> reason -> explicit review and confirmation. */
public final class PunishMenuController implements Listener {
    private static final String MENU = "modules/moderation/punish-menu.yml";
    private static final String CONFIG = "modules/moderation/config.yml";
    private static final String PERMISSION = "essentialsdx.command.punish";
    private static final Map<String, Integer> CONTROLS = Map.ofEntries(
            Map.entry("target", 4), Map.entry("step", 40), Map.entry("back", 48),
            Map.entry("close", 49), Map.entry("previous", 45), Map.entry("next", 53),
            Map.entry("preview", 22), Map.entry("confirm", 30), Map.entry("cancel", 32));
    private final ConfigurationManager configurations;
    private final MessageService messages;
    private final PlatformScheduler scheduler;
    private final PunishmentService punishments;
    private final RegionalBackend regional;

    public interface RegionalBackend {
        /** Both authority checks run on the actor's owner and return null when unavailable. */
        Object actorAuthority(Player actor);
        Object authority(Player actor, OfflinePlayer target);
        CompletionStage<Integer> count(Player actor, OfflinePlayer target);
        CompletionStage<RegionalReview> review(Player actor, OfflinePlayer target, String preset, String evidence);
        CompletionStage<RegionalApplied> submit(Player actor, OfflinePlayer target, String preset, String evidence, Object capability);
        default boolean supports(PunishmentType type) { return true; }
    }

    public record RegionalReview(PunishmentType type, Duration duration, long previousOffences, Object capability) { }
    public record RegionalApplied(PunishmentType type, Duration duration) { }

    /** User-facing policy denial. Unexpected backend errors use generic feedback. */
    public static final class RegionalRejection extends RuntimeException {
        @java.io.Serial private static final long serialVersionUID = 1L;
        public RegionalRejection(String problem) { super(problem); }
    }

    /** A write may already have happened. The safe message includes its audit reference. */
    public static final class RegionalUnconfirmed extends RuntimeException {
        @java.io.Serial private static final long serialVersionUID = 1L;
        public RegionalUnconfirmed(String problem) { super(problem); }
    }

    public PunishMenuController(final ConfigurationManager configurations, final MessageService messages,
                                final PunishmentService punishments,
                               final PlatformScheduler scheduler) {
        this(configurations, messages, scheduler, punishments, null);
    }

    public PunishMenuController(ConfigurationManager configurations, MessageService messages,
                                RegionalBackend regional, PlatformScheduler scheduler) {
        this(configurations, messages, scheduler, null, regional);
    }

    private PunishMenuController(ConfigurationManager configurations, MessageService messages, PlatformScheduler scheduler,
                                 PunishmentService punishments, RegionalBackend regional) {
        this.configurations = configurations;
        this.messages = messages;
        this.scheduler = scheduler;
        this.punishments = punishments;
        this.regional = regional;
    }

    public void open(final Player staff, final OfflinePlayer target, final String evidence) {
        if (regional == null) {
            openCategories(staff, target, evidence, null);
            return;
        }
        if (!staff.hasPermission(PERMISSION)) {
            messages.send(staff, "error.no-permission");
            return;
        }
        final var actor = regional.actorAuthority(staff);
        final var pair = regional.authority(staff, target);
        if (actor == null || pair == null || !enabled()) {
            messages.send(staff, "error.action-recheck");
            return;
        }
        var flow = new RegionalFlow(staff, target, actor, pair, configurations.revision());
        var loading = loading(staff, flow, "Cʜᴇᴄᴋɪɴɢ Hɪsᴛᴏʀʏ");
        if (MenuPresentation.currentInventory(messages, staff) != loading.inventory) return;
        complete(staff, () -> read(() -> regional.count(staff, target)).handle((count, failure) -> count)
                .thenCombine(skin(target), TargetDetails::new), (details, failure) -> {
            if (!finishLoading(staff, flow, loading)) return;
            if (details != null) flow.details = details;
            openCategories(staff, target, evidence, flow);
        });
    }

    private void openCategories(Player staff, OfflinePlayer target, String evidence, RegionalFlow flow) {
        final int size = size();
        final Session session = session(configurations.file(MENU).getString(
                "title-categories", "Pᴜɴɪsʜ · <player>"), Map.of("player", name(target)), size, flow);
        addTarget(session, target, "1", "Choose a category");
        addStep(session.inventory, "1", "3", "Choose a category");
        final ConfigurationSection categories = configurations.file(MENU).getConfigurationSection("categories");
        int visible = 0;
        final java.util.Set<Integer> occupied = new java.util.HashSet<>(controls(size).values());
        if (categories != null) {
            for (final String category : categories.getKeys(false)) {
                final String root = category + '.';
                if (!categories.getBoolean(root + "enabled", true)
                        || !allowed(staff, categories.getString(root + "permission", ""))) {
                    continue;
                }
                final int slot = MenuSlots.claim(categories.getInt(root + "slot", 19 + visible * 2), size, occupied);
                session.inventory.setItem(slot, item(material(categories.getString(root + "material", "PAPER"),
                        Material.PAPER), categories.getString(root + "name", readable(category)),
                        categories.getStringList(root + "lore"), Map.of("player", name(target))));
                session.action(slot, clicker -> openReasons(clicker, target, category, 0, evidence, flow));
                visible++;
            }
        }
        if (visible == 0) {
            session.inventory.setItem(bounded(configurations.file(MENU).getInt("empty-slot", 22), size),
                    configuredItem("empty", Material.BARRIER, Map.of()));
        }
        addClose(session);
        show(staff, session);
    }

    private void openReasons(final Player staff, final OfflinePlayer target, final String category,
                             final int requestedPage, final String evidence, final RegionalFlow flow) {
        if (flow != null && !allowed(staff, configurations.file(MENU).getString("categories." + category + ".permission", ""))) {
            messages.send(staff, "error.no-permission");
            return;
        }
        final List<Definition> definitions = definitions(staff, category);
        final int size = size();
        final List<Integer> contentSlots = contentSlots(size);
        final int pages = Math.max(1, (definitions.size() + contentSlots.size() - 1) / contentSlots.size());
        final int page = Math.max(0, Math.min(pages - 1, requestedPage));
        final Session session = session(configurations.file(MENU).getString(
                "title-reasons", "<category> · <player>"), Map.of(
                "category", readable(category), "player", name(target)), size, flow);
        addTarget(session, target, "2", readable(category));
        addStep(session.inventory, "2", "3", "Choose a specific violation");
        if (definitions.isEmpty()) {
            session.inventory.setItem(bounded(configurations.file(MENU).getInt("empty-slot", 22), size),
                    configuredItem("empty", Material.BARRIER, Map.of()));
        } else {
            final int from = page * contentSlots.size();
            final int to = Math.min(definitions.size(), from + contentSlots.size());
            for (int index = from; index < to; index++) {
                final Definition definition = definitions.get(index);
                final List<String> lore = new ArrayList<>(definition.description);
                lore.add("");
                lore.add("<muted>Action:</muted> <body>" + readable(definition.type.name()) + "</body>");
                lore.add("<muted>Duration:</muted> <body>" + DurationParser.describe(
                        definition.duration.toMillis()) + "</body>");
                lore.add("");
                lore.add("<lime>Click to review before applying.</lime>");
                final int slot = contentSlots.get(index - from);
                session.inventory.setItem(slot, item(definition.material, definition.name, lore, Map.of()));
                session.action(slot, clicker -> openConfirm(clicker, target, definition, evidence, flow));
            }
        }
        addPagination(session, target, category, page, pages, evidence);
        final int back = configuredSlot("back", 48, size);
        session.inventory.setItem(back, configuredItem("back", Material.ORANGE_DYE, Map.of()));
        session.action(back, clicker -> openCategories(clicker, target, evidence, flow));
        addClose(session);
        show(staff, session);
    }

    private void openConfirm(final Player staff, final OfflinePlayer target, final Definition selected, final String evidence,
                             final RegionalFlow flow) {
        final long revision = configurations.revision();
        // Refresh both the displayed reason and policy from the same currently active configuration.
        final Definition definition = definitions(staff, selected.category).stream()
                .filter(candidate -> candidate.id.equals(selected.id)).findFirst().orElse(null);
        if (definition == null) {
            messages.send(staff, "error.no-permission");
            return;
        }
        if (flow != null) {
            beginRegionalReview(staff, flow, definition, evidence);
            return;
        }
        final var reviewed = punishments.review(target, definition.id);
        if (configurations.revision() != revision) {
            messages.sendRaw(staff, "<orange>Configuration changed. Reopen /punish to review the current policy.</orange>");
            return;
        }
        showConfirmation(staff, target, definition, evidence, null,
                new ReviewDisplay(reviewed.type(), reviewed.duration(), reviewed.previousOffences(),
                        clicker -> punishments.submitPreset(clicker, target, definition.id, evidence, reviewed,
                                record -> applied(clicker, target, record.type(), Duration.ofMillis(record.durationMillis())))));
    }

    private void beginRegionalReview(Player staff, RegionalFlow flow, Definition definition, String evidence) {
        if (!checkPreset(staff, definition)) return;
        var loading = loading(staff, flow, "Rᴇᴠɪᴇᴡɪɴɢ Aᴄᴛɪᴏɴ");
        if (MenuPresentation.currentInventory(messages, staff) != loading.inventory) return;
        complete(staff, () -> read(() -> regional.review(staff, flow.target, definition.id, evidence)), (review, failure) -> {
            if (!finishLoading(staff, flow, loading)) return;
            if (failure != null || review == null || review.capability() == null) {
                MenuPresentation.close(messages, staff);
                if (!reportedRejection(staff, failure)) {
                    messages.send(staff, "moderation.denied",
                            Map.of("problem", "The punishment could not be reviewed. Reopen /punish to try again."));
                }
                return;
            }
            if (!checkPreset(staff, definition)) {
                MenuPresentation.close(messages, staff);
                return;
            }
            if (!staff.hasPermission(com.dravorax.essentialsdx.moderation.PunishmentPolicy.actionPermission(review.type()))) {
                MenuPresentation.close(messages, staff);
                messages.send(staff, "error.no-permission");
                return;
            }
            showConfirmation(staff, flow.target, definition, evidence, flow,
                    new ReviewDisplay(review.type(), review.duration(), review.previousOffences(),
                            clicker -> submitRegional(clicker, flow, definition, evidence, review)));
        });
    }

    private void submitRegional(Player staff, RegionalFlow flow, Definition definition, String evidence, RegionalReview review) {
        if (!staff.hasPermission(com.dravorax.essentialsdx.moderation.PunishmentPolicy.actionPermission(review.type()))) {
            messages.send(staff, "error.no-permission");
            return;
        }
        complete(staff, () -> regional.submit(staff, flow.target, definition.id, evidence, review.capability()), (saved, failure) -> {
            // A committed kick/ban can retire the target before this receipt arrives.
            if (!actorCurrent(staff, flow)) return;
            if (failure != null || saved == null) {
                if (failureCause(failure) instanceof RegionalUnconfirmed unconfirmed) {
                    messages.sendRaw(staff, "<orange><problem></orange>", Map.of("problem", unconfirmed.getMessage()));
                } else if (!reportedRejection(staff, failure)) {
                    messages.sendRaw(staff, configurations.file(MENU).getString("submission-unconfirmed-message",
                            "<orange>Oᴜᴛᴄᴏᴍᴇ Uɴᴄᴏɴғɪʀᴍᴇᴅ</orange> <muted>Check /history before trying again.</muted>"));
                }
            } else if (immediate(saved.type())) {
                messages.sendRaw(staff, saved.type() == PunishmentType.KICK ? "<lime>Requested a kick for <player>.</lime>"
                        : "<lime>Warned <player>.</lime>", Map.of("player", name(flow.target)));
                messages.sound(staff, "success", 0.6f, 1.1f);
            } else applied(staff, flow.target, saved.type(), saved.duration());
        });
    }

    private void showConfirmation(Player staff, OfflinePlayer target, Definition definition, String evidence,
                                  RegionalFlow flow, ReviewDisplay reviewed) {
        final int size = size();
        final Session session = session(configurations.file(MENU).getString(
                "title-confirm", "Cᴏɴғɪʀᴍ · <player>"), Map.of("player", name(target)), size, flow);
        addTarget(session, target, "3", definition.reason);
        addStep(session.inventory, "3", "3", "Review the permanent audit record");
        final Map<String, Object> values = Map.of(
                "player", name(target), "reason", definition.reason,
                "type", readable(reviewed.type().name()),
                "duration", regional != null && immediate(reviewed.type()) ? "Immediate"
                        : DurationParser.describe(reviewed.duration().toMillis()),
                "category", readable(definition.category));
        final int preview = configuredSlot("preview", 22, size);
        final ItemStack reviewItem = configuredItem("preview", definition.material, values);
        final ItemMeta reviewMeta = reviewItem.getItemMeta();
        final List<String> reviewLore = new ArrayList<>(reviewMeta.hasLore() ? reviewMeta.getLore() : List.of());
        reviewLore.add(messages.menuLegacy("<orange>Previous offences: <count></orange>", Map.of("count", reviewed.previousOffences())));
        reviewLore.add(messages.menuLegacy("<muted>Evidence: <evidence></muted>",
                Map.of("evidence", evidence == null || evidence.isBlank() ? "None supplied" : evidence)));
        reviewMeta.setLore(reviewLore);
        reviewItem.setItemMeta(reviewMeta);
        session.inventory.setItem(preview, reviewItem);

        final int confirm = configuredSlot("confirm", 30, size);
        session.inventory.setItem(confirm, configuredItem("confirm", Material.RED_CONCRETE, values));
        session.action(confirm, clicker -> {
            if (checkPreset(clicker, definition)) reviewed.apply().accept(clicker);
        });
        final int cancel = configuredSlot("cancel", 32, size);
        session.inventory.setItem(cancel, configuredItem("cancel", Material.ORANGE_DYE, values));
        session.action(cancel, clicker -> openReasons(clicker, target, definition.category, 0, evidence, flow));
        addClose(session);
        show(staff, session);
    }

    private boolean checkPreset(Player clicker, Definition definition) {
        String category = "categories." + definition.category + ".";
        String preset = "punishments." + definition.id + ".";
        var menu = configurations.file(MENU);
        var config = configurations.file(CONFIG);
        if (!allowed(clicker, menu.getString(category + "permission", ""))
                || !allowed(clicker, config.getString(preset + "permission", ""))) {
            messages.send(clicker, "error.no-permission");
            return false;
        }
        if (!enabled() || !menu.getBoolean(category + "enabled", true) || !config.getBoolean(preset + "enabled", true)) {
            messages.send(clicker, "error.module-disabled", Map.of("module", "moderation"));
            return false;
        }
        return true;
    }

    private void applied(Player staff, OfflinePlayer target, PunishmentType type, Duration duration) {
        messages.send(staff, "moderation.applied", Map.of("player", name(target), "type", readable(type.name()),
                "duration", DurationParser.describe(duration.toMillis())));
        messages.sound(staff, "success", 0.6f, 1.1f);
    }

    private void addTarget(final Session session, final OfflinePlayer target, final String step,
                           final String selection) {
        var flow = session.flow;
        Object records = flow == null ? punishments.history(target.getUniqueId()).size()
                : flow.details.count() == null ? configurations.file(MENU).getString("records-unavailable", "Unavailable")
                : flow.details.count();
        final Map<String, Object> values = Map.of(
                "player", name(target), "records", records,
                "step", step, "selection", selection);
        var inventory = session.inventory;
        final int slot = configuredSlot("target", 4, inventory.getSize());
        final ItemStack head = configuredItem("target", Material.PLAYER_HEAD, values);
        if (head.getItemMeta() instanceof SkullMeta skull) {
            if (flow == null) skull.setOwningPlayer(target);
            else if (flow.details.skin() != null) skull.setOwnerProfile(flow.details.skin());
            head.setItemMeta(skull);
        }
        inventory.setItem(slot, head);
    }

    private void addStep(final Inventory inventory, final String step, final String total,
                         final String instruction) {
        inventory.setItem(configuredSlot("step", 40, inventory.getSize()),
                configuredItem("step", Material.COMPASS, Map.of(
                        "step", step, "total", total, "instruction", instruction)));
    }

    private void addPagination(final Session session, final OfflinePlayer target,
                               final String category, final int page, final int pages, final String evidence) {
        if (page > 0) {
            final int previous = configuredSlot("previous", 45, session.inventory.getSize());
            session.inventory.setItem(previous, configuredItem("previous", Material.ORANGE_DYE,
                    Map.of("page", page, "pages", pages)));
            session.action(previous, clicker -> openReasons(clicker, target, category, page - 1, evidence, session.flow));
        }
        if (page + 1 < pages) {
            final int next = configuredSlot("next", 53, session.inventory.getSize());
            session.inventory.setItem(next, configuredItem("next", Material.LIME_DYE,
                    Map.of("page", page + 2, "pages", pages)));
            session.action(next, clicker -> openReasons(clicker, target, category, page + 1, evidence, session.flow));
        }
    }

    private List<Definition> definitions(final Player staff, final String category) {
        final ConfigurationSection section = configurations.file(CONFIG).getConfigurationSection("punishments");
        if (section == null) {
            return List.of();
        }
        final List<Definition> definitions = new ArrayList<>();
        for (final String id : section.getKeys(false)) {
            final String root = id + '.';
            if (!section.getBoolean(root + "enabled", true)
                    || !section.getString(root + "category", "").equalsIgnoreCase(category)
                    || !allowed(staff, section.getString(root + "permission", ""))) {
                continue;
            }
            try {
                final PunishmentType type = PunishmentType.valueOf(
                        section.getString(root + "type", "WARN").toUpperCase(Locale.ROOT));
                if (regional != null && !regional.supports(type)) continue;
                if (!staff.hasPermission(com.dravorax.essentialsdx.moderation.PunishmentPolicy.actionPermission(type))) continue;
                final Duration duration = DurationParser.parse(section.getString(root + "duration", "permanent"))
                        .orElse(Duration.ZERO);
                definitions.add(new Definition(id, category, type, duration,
                        material(section.getString(root + "material", "PAPER"), Material.PAPER),
                        section.getString(root + "name", readable(id)),
                        section.getString(root + "reason", readable(id)),
                        section.getString(root + "evidence", "Preset selected in /punish: " + id),
                        section.getStringList(root + "description")));
            } catch (final IllegalArgumentException ignored) {
                // Validation reports malformed definitions; this screen remains usable.
            }
        }
        definitions.sort(Comparator.comparing(Definition::id));
        return definitions;
    }

    private Session session(final String title, final Map<String, ?> values, final int size, RegionalFlow flow) {
        final Session session = new Session(flow);
        session.inventory = MenuPresentation.create(messages, session, size, messages.menuLegacy(title, values), "punish");
        final ItemStack filler = configuredItem("filler", Material.BLACK_STAINED_GLASS_PANE, Map.of());
        for (int slot = 0; configurations.file(MENU).getBoolean("fill-unused-slots", false) && slot < size; slot++) {
            session.inventory.setItem(slot, filler);
        }
        return session;
    }

    private void addClose(final Session session) {
        final int close = configuredSlot("close", 49, session.inventory.getSize());
        session.inventory.setItem(close, configuredItem("close", Material.BARRIER, Map.of()));
        session.action(close, clicker -> { });
    }

    private void show(final Player staff, final Session session) {
        show(staff, session, true);
    }

    private void show(Player staff, Session session, boolean playSound) {
        MenuPresentation.open(messages, staff, session.inventory, session.actions.keySet(),
                (slot, click) -> select(staff, session, slot));
        if (playSound) messages.sound(staff, "menu-open", 0.4f, 1.25f);
    }

    private Session loading(Player staff, RegionalFlow flow, String label) {
        var settings = configurations.file(MENU);
        int size = size();
        var view = session(settings.getString("title-loading", "<title><bold><step></bold> · <player></title>"),
                Map.of("step", label, "player", name(flow.target)), size, flow);
        int preview = configuredSlot("preview", 22, size);
        view.inventory.setItem(preview, item(material(settings.getString("loading-material"), Material.CLOCK),
                settings.getString("loading-name", "<aqua><step></aqua>"), settings.getStringList("loading-lore"),
                Map.of("step", label)));
        addClose(view);
        show(staff, view, false);
        return view;
    }

    private boolean finishLoading(Player staff, RegionalFlow flow, Session loading) {
        if (MenuPresentation.currentInventory(messages, staff) != loading.inventory) return false;
        if (pairCurrent(staff, flow)) return true;
        MenuPresentation.close(messages, staff);
        if (actorCurrent(staff, flow)) messages.send(staff, "error.action-recheck");
        return false;
    }

    private boolean enabled() {
        var config = configurations.file(CONFIG);
        return config.getBoolean("enabled", true) && config.getBoolean("commands.punish", true);
    }

    private boolean actorCurrent(Player staff, RegionalFlow flow) {
        return staff == flow.actor && staff.isOnline() && Bukkit.getPlayer(staff.getUniqueId()) == staff
                && flow.revision == configurations.revision() && enabled() && staff.hasPermission(PERMISSION)
                && flow.actorAuthority.equals(regional.actorAuthority(staff));
    }

    private boolean pairCurrent(Player staff, RegionalFlow flow) {
        return actorCurrent(staff, flow) && flow.pairAuthority.equals(regional.authority(staff, flow.target));
    }

    private CompletableFuture<PlayerProfile> skin(OfflinePlayer target) {
        if (!(target instanceof Player player)) return CompletableFuture.completedFuture(null);
        var profile = new CompletableFuture<PlayerProfile>();
        scheduler.runEntity(player, () -> {
            try {
                if (!player.isOnline() || Bukkit.getPlayer(player.getUniqueId()) != player) {
                    profile.complete(null);
                    return;
                }
                PlayerProfile snapshot = player.getPlayerProfile().clone();
                profile.complete(snapshot.getTextures().getSkin() == null ? null : snapshot);
            } catch (RuntimeException unavailable) {
                profile.complete(null);
            }
        }, () -> profile.complete(null));
        return profile.completeOnTimeout(null, 3, TimeUnit.SECONDS);
    }

    private static <T> CompletableFuture<T> read(Supplier<CompletionStage<T>> request) {
        try {
            return request.get().thenApply(value -> value).toCompletableFuture().orTimeout(5, TimeUnit.SECONDS);
        } catch (RuntimeException failure) {
            return CompletableFuture.failedFuture(failure);
        }
    }

    private <T> void complete(Player staff, Supplier<CompletionStage<T>> request, BiConsumer<T, Throwable> finish) {
        CompletionStage<T> stage;
        try {
            stage = java.util.Objects.requireNonNull(request.get());
        } catch (RuntimeException failure) {
            stage = CompletableFuture.failedFuture(failure);
        }
        stage.whenComplete((result, failure) -> scheduler.runEntity(staff, () -> finish.accept(result, failure), () -> { }));
    }

    private boolean reportedRejection(Player staff, Throwable failure) {
        Throwable cause = failureCause(failure);
        if (!(cause instanceof RegionalRejection) || cause.getMessage() == null) return false;
        messages.send(staff, "moderation.denied", Map.of("problem", cause.getMessage()));
        return true;
    }

    private static Throwable failureCause(Throwable failure) {
        while (failure instanceof CompletionException wrapped && wrapped.getCause() != null) failure = wrapped.getCause();
        return failure;
    }

    private static boolean immediate(PunishmentType type) {
        return type == PunishmentType.WARN || type == PunishmentType.KICK;
    }

    private List<Integer> contentSlots(final int size) {
        return MenuSlots.content(configurations.file(MENU).getIntegerList("reason-slots"), size,
                java.util.Set.copyOf(controls(size).values()));
    }

    private ItemStack configuredItem(final String key, final Material fallback, final Map<String, ?> values) {
        return item(material(configurations.file(MENU).getString(key + "-material", fallback.name()), fallback),
                configurations.file(MENU).getString(key + "-name", key),
                configurations.file(MENU).getStringList(key + "-lore"), values);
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

    private int size() {
        final int configured = configurations.file(MENU).getInt("size", 54);
        final int clamped = Math.max(27, Math.min(54, configured));
        return clamped - clamped % 9;
    }

    private int configuredSlot(final String key, final int fallback, final int size) {
        return controls(size).getOrDefault(key, bounded(fallback, size));
    }

    private Map<String, Integer> controls(final int size) {
        return MenuSlots.controls(configurations.file(MENU), size, CONTROLS);
    }

    private static int bounded(final int slot, final int size) {
        return Math.max(0, Math.min(size - 1, slot));
    }

    private static Material material(final String name, final Material fallback) {
        final Material selected = Material.matchMaterial(name == null ? "" : name);
        return selected == null || !selected.isItem() ? fallback : selected;
    }

    private static boolean allowed(final Player player, final String permission) {
        return permission == null || permission.isBlank() || player.hasPermission(permission);
    }

    private static String readable(final String value) {
        final String normalized = value.toLowerCase(Locale.ROOT).replace('_', ' ').replace('-', ' ');
        return normalized.isEmpty() ? value : Character.toUpperCase(normalized.charAt(0)) + normalized.substring(1);
    }

    private static String name(final OfflinePlayer player) {
        return player.getName() == null ? player.getUniqueId().toString() : player.getName();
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
        if (slot < 0 || slot >= session.inventory.getSize()) return;
        if (session.flow != null && player != session.flow.actor) return;
        final Consumer<Player> action = session.actions.get(slot);
        if (action != null) {
            MenuTransitions.nextTick(messages, scheduler, player, session.inventory, () -> {
                MenuPresentation.close(messages, player);
                if (!player.hasPermission(PERMISSION)) {
                    messages.send(player, "error.no-permission");
                } else if (session.flow != null && !pairCurrent(player, session.flow)) {
                    messages.send(player, "error.action-recheck");
                } else {
                    action.accept(player);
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

    private record Definition(String id, String category, PunishmentType type, Duration duration,
                              Material material, String name, String reason, String evidence,
                              List<String> description) { }

    private record ReviewDisplay(PunishmentType type, Duration duration, long previousOffences, Consumer<Player> apply) { }
    private record TargetDetails(Integer count, PlayerProfile skin) { }

    private static final class RegionalFlow {
        private final Player actor;
        private final OfflinePlayer target;
        private final Object actorAuthority;
        private final Object pairAuthority;
        private final long revision;
        private TargetDetails details = new TargetDetails(null, null);

        private RegionalFlow(Player actor, OfflinePlayer target, Object actorAuthority, Object pairAuthority, long revision) {
            this.actor = actor;
            this.target = target;
            this.actorAuthority = actorAuthority;
            this.pairAuthority = pairAuthority;
            this.revision = revision;
        }
    }

    private static final class Session implements InventoryHolder {
        private final Map<Integer, Consumer<Player>> actions = new LinkedHashMap<>();
        private final RegionalFlow flow;
        private Inventory inventory;

        private Session(RegionalFlow flow) { this.flow = flow; }

        private void action(final int slot, final Consumer<Player> action) {
            actions.put(slot, action);
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }
}
