package com.dravorax.essentialsdx.regional;

import com.dravora.multiregion.api.player.FencedPlayerWrite;
import com.dravorax.essentialsdx.command.CommandContext;
import com.dravorax.essentialsdx.command.CommandRegistry;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.module.ModuleManager.Module;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;
import org.bukkit.entity.Player;

/** Operator reviews bind one worker entity, configuration revision and persisted spawn revision. */
final class RegionalSpawnCommands implements AutoCloseable {
    interface Backend {
        void firstSpawn(Player player, RegionalSettings.Destination destination);
        CompletionStage<Optional<Edit>> prepare(Player player, RegionalSettings.Destination destination, boolean first);
        CompletionStage<Boolean> save(Player player, Edit edit, BooleanSupplier ownerGuard);
    }

    record Edit(RegionalSettings.Destination destination, boolean first, RegionalSettings.Point point,
                FencedPlayerWrite authority, long expectedRevision, UUID operationId, long boundaryRevision) { }

    private static final String FILE = "modules/spawn/config.yml";
    private static final String PREFIX = "essentialsdx.command.";
    private static final int MAX_REVIEWS = 128;
    private static final long REVIEW_WINDOW = TimeUnit.SECONDS.toNanos(60);
    private static final long PREPARE_WINDOW = TimeUnit.SECONDS.toNanos(10);
    private static final String CHANGED = "This review expired or your worker session, permission or configuration changed. Review the spawn again.";

    private final ConfigurationManager configs;
    private final PlatformScheduler scheduler;
    private final MessageService messages;
    private final RegionalSettings settings;
    private final Backend backend;
    private final LongSupplier clock;
    private final Map<UUID, Review> reviews = new HashMap<>();
    private volatile boolean closed;

    RegionalSpawnCommands(ConfigurationManager configs, PlatformScheduler scheduler, MessageService messages,
                          RegionalSettings settings, Backend backend) {
        this(configs, scheduler, messages, settings, backend, System::nanoTime);
    }

    RegionalSpawnCommands(ConfigurationManager configs, PlatformScheduler scheduler, MessageService messages,
                          RegionalSettings settings, Backend backend, LongSupplier clock) {
        this.configs = configs;
        this.scheduler = scheduler;
        this.messages = messages;
        this.settings = settings;
        this.backend = backend;
        this.clock = clock;
    }

    void install(CommandRegistry commands) {
        commands.register("firstspawn", PREFIX + "firstspawn", Module.SPAWN,
                this::firstSpawn, context -> suggestions(context, false));
        commands.register("setspawn", PREFIX + "setspawn", Module.SPAWN,
                context -> edit(context, false), context -> suggestions(context, true));
        commands.register("setfirstspawn", PREFIX + "setfirstspawn", Module.SPAWN,
                context -> edit(context, true), context -> suggestions(context, true));
    }

    boolean firstSpawn(CommandContext context) {
        var player = context.player().orElse(null);
        if (player == null) return true;
        if (!commandAllowed(player, "firstspawn")) return true;
        if (context.arguments().length > 1) {
            usage(context, "/firstspawn [destination]");
            return true;
        }
        var destination = select(player, context.argument(0), false, "firstspawn");
        if (destination != null) backend.firstSpawn(player, destination);
        return true;
    }

    boolean edit(CommandContext context, boolean first) {
        Player player = context.player().orElse(null);
        if (player == null) return true;
        String command = first ? "setfirstspawn" : "setspawn";
        if (!commandAllowed(player, command)) return true;
        boolean confirming = context.arguments().length == 3 && context.lowerArgument(1).equals("confirm");
        if (context.arguments().length > 1 && !confirming) {
            usage(context, "/" + command + " [destination] | /" + command + " <destination> confirm <token>");
            return true;
        }
        var selected = select(player, context.argument(0), true, command);
        if (selected == null) return true;

        if (confirming) {
            var review = consume(player, selected, first, context.argument(2));
            if (review == null) {
                message(player, CHANGED);
                return true;
            }
            save(player, command, review);
        } else {
            prepare(player, command, selected, first);
        }
        return true;
    }

    private void prepare(Player player, String command, RegionalSettings.Destination destination, boolean first) {
        var draft = new Review(player.getUniqueId(), player.getEntityId(), configs.revision(), UUID.randomUUID(),
                null, false, clock.getAsLong() + PREPARE_WINDOW);
        if (!reserve(draft)) {
            message(player, "Spawn reviews are busy. Try again in a moment.");
            return;
        }
        RegionalStages.read(() -> backend.prepare(player, destination, first), 8, TimeUnit.SECONDS)
                .whenComplete((proposal, error) -> scheduler.runEntity(player, () -> {
                    if (!current(player, command, destination, draft)) {
                        discard(draft);
                        message(player, CHANGED);
                        return;
                    }
                    Edit edit = error == null ? proposal.orElse(null) : null;
                    if (edit == null || !validProposal(destination, first, edit)) {
                        discard(draft);
                        message(player, "Could not review this spawn. Stand on a safe, full-height block in the destination region and retry.");
                        return;
                    }
                    if (publish(draft, edit)) sendReview(player, command, draft.token, edit);
                }, () -> discard(draft)));
    }

    private boolean validProposal(RegionalSettings.Destination destination, boolean first, Edit edit) {
        return destination.equals(edit.destination()) && edit.first() == first
                && edit.point() != null && destination.world().equals(edit.point().worldId())
                && edit.point().y() == Math.rint(edit.point().y())
                && edit.authority() != null && settings.serverId().equals(edit.authority().serverId())
                && edit.expectedRevision() >= 0L && edit.operationId() != null && edit.boundaryRevision() >= 0L;
    }

    private void sendReview(Player player, String command, UUID token, Edit edit) {
        var point = edit.point();
        messages.sendRaw(player, "<aqua><bold>Rᴇᴠɪᴇᴡ sᴘᴀᴡɴ</bold></aqua><newline>"
                        + "<gray><kind> · <destination> · <position></gray><newline>"
                        + "<lime>Confirm within 60 seconds</lime><newline><white><command></white>",
                Map.of("kind", edit.first() ? "First spawn" : "Regular spawn", "destination", edit.destination().id(),
                        "position", String.format(Locale.ROOT, "%.2f, %.0f, %.2f", point.x(), point.y(), point.z()),
                        "command", "/" + command + " " + edit.destination().id() + " confirm " + token));
    }

    private void save(Player player, String command, Review reviewed) {
        Edit edit = reviewed.edit;
        BooleanSupplier canSave = () -> current(player, command, edit.destination(), reviewed);
        try {
            backend.save(player, edit, canSave).whenComplete((saved, error) -> {
                if (!discard(reviewed)) return;
                scheduler.runEntity(player, () -> {
                    if (closed) return;
                    if (error != null) {
                        messages.sendRaw(player, "<orange>The spawn save was not confirmed. Review the destination before retrying.</orange>"
                                + " <gray>Reference <reference></gray>", Map.of("reference", edit.operationId()));
                    } else if (!Boolean.TRUE.equals(saved)) {
                        message(player, "The spawn changed or is unavailable. Review the destination again before saving.");
                    } else {
                        messages.send(player, edit.first() ? "spawn.first-set" : "spawn.set");
                        messages.sound(player, "success", .55f, 1.35f);
                    }
                }, () -> { });
            });
        } catch (RuntimeException error) {
            discard(reviewed);
            message(player, "The spawn save could not be requested. Review the destination again.");
        }
    }

    private List<String> suggestions(CommandContext context, boolean editing) {
        if (closed || !(context.sender() instanceof Player player)) return List.of();
        if (context.arguments().length <= 1)
            return choices(player, editing).stream().map(RegionalSettings.Destination::id).toList();
        if (editing && context.arguments().length == 2 && eligible(player, settings.destinations().get(context.lowerArgument(0)), true))
            return List.of("confirm");
        return List.of();
    }

    private RegionalSettings.Destination select(Player player, String requested, boolean editing, String command) {
        if (!requested.isEmpty()) {
            var destination = settings.destinations().get(requested.toLowerCase(Locale.ROOT));
            if (eligible(player, destination, editing)) return destination;
            message(player, editing ? "This destination cannot be edited from your world on this worker." : "No accessible spawn has that destination ID.");
            return null;
        }
        var choices = choices(player, editing);
        if (choices.size() == 1) return choices.getFirst();
        if (choices.isEmpty()) {
            message(player, editing ? "No editable spawn destinations match your world on this worker." : "No accessible spawn destinations are configured.");
            return null;
        }
        messages.sendRaw(player, "<gray>Choose a destination with <white><command></white>.</gray><newline><aqua><names></aqua>",
                Map.of("command", "/" + command + " <destination>", "names",
                        String.join(", ", choices.stream().limit(16).map(RegionalSettings.Destination::id).toList())
                                + (choices.size() > 16 ? " … (more in tab completion)" : "")));
        return null;
    }

    private List<RegionalSettings.Destination> choices(Player player, boolean editing) {
        return settings.destinations().values().stream().filter(destination -> eligible(player, destination, editing))
                .sorted(Comparator.comparing(RegionalSettings.Destination::id)).toList();
    }

    private boolean eligible(Player player, RegionalSettings.Destination destination, boolean editing) {
        if (destination == null || !destination.permission().isBlank() && !player.hasPermission(destination.permission()))
            return false;
        if (!editing) return true;
        String worldName = settings.worlds().get(destination.world());
        return settings.servedRegions().contains(destination.region()) && worldName != null
                && worldName.equals(player.getWorld().getName());
    }

    private boolean commandAllowed(Player player, String command) {
        if (closed || !player.isOnline()) return false;
        if (!player.hasPermission(PREFIX + command)) {
            messages.send(player, "error.no-permission");
            return false;
        }
        return enabled(command);
    }

    private boolean enabled(String command) {
        var config = configs.file(FILE);
        return configs.file(RegionalSettings.FILE).getBoolean("enabled", false)
                && config.getBoolean("enabled", true) && config.getBoolean("commands." + command, true);
    }

    private boolean current(Player player, String command, RegionalSettings.Destination destination, Review review) {
        return tracked(review) && !expired(review.deadline) && player.isOnline() && player.getEntityId() == review.entity
                && configs.revision() == review.configRevision && player.hasPermission(PREFIX + command)
                && enabled(command) && eligible(player, destination, true);
    }

    private synchronized boolean reserve(Review draft) {
        reviews.values().removeIf(review -> expired(review.deadline));
        var existing = reviews.get(draft.actor);
        if (closed || existing == null && reviews.size() >= MAX_REVIEWS
                || existing != null && (existing.edit == null || existing.confirming)) return false;
        reviews.put(draft.actor, draft);
        return true;
    }

    private synchronized boolean publish(Review draft, Edit edit) {
        return !closed && !expired(draft.deadline) && reviews.replace(draft.actor, draft,
                new Review(draft.actor, draft.entity, draft.configRevision, draft.token, edit, false, clock.getAsLong() + REVIEW_WINDOW));
    }

    private synchronized boolean discard(Review draft) {
        return reviews.remove(draft.actor, draft);
    }

    private synchronized boolean tracked(Review review) {
        return !closed && reviews.get(review.actor) == review;
    }

    synchronized void retire(UUID actor) {
        reviews.remove(actor);
    }

    private synchronized Review consume(Player player, RegionalSettings.Destination selected, boolean first, String token) {
        UUID actor = player.getUniqueId();
        var review = reviews.get(actor);
        if (review == null) return null;
        if (expired(review.deadline)) {
            reviews.remove(actor);
            return null;
        }
        if (review.edit == null || review.confirming || review.entity != player.getEntityId()
                || review.configRevision != configs.revision() || review.edit.first() != first
                || !review.edit.destination().equals(selected) || !review.token.toString().equalsIgnoreCase(token)) return null;
        var confirmed = new Review(actor, review.entity, review.configRevision, review.token, review.edit, true, review.deadline);
        reviews.put(actor, confirmed);
        return confirmed;
    }

    private boolean expired(long deadline) {
        return clock.getAsLong() - deadline >= 0L;
    }

    private void usage(CommandContext context, String usage) {
        messages.send(context.sender(), "error.invalid-arguments", Map.of("usage", usage));
    }

    private void message(Player player, String problem) {
        messages.sendRaw(player, "<orange><problem></orange>", Map.of("problem", problem));
    }

    @Override
    public synchronized void close() {
        closed = true;
        reviews.clear();
    }

    private record Review(UUID actor, int entity, long configRevision, UUID token, Edit edit, boolean confirming, long deadline) { }
}
