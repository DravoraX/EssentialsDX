package com.dravorax.essentialsdx.moderation;

import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.EnumSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

public final class PunishmentService {
    private static final String CONFIG = "modules/moderation/config.yml";
    private static final UUID CONSOLE_ID = new UUID(0L, 0L);
    private static final Set<PunishmentType> BANS = EnumSet.of(
            PunishmentType.BAN, PunishmentType.TEMP_BAN, PunishmentType.BLACKLIST);
    private static final Set<PunishmentType> MUTES = EnumSet.of(
            PunishmentType.MUTE, PunishmentType.TEMP_MUTE);
    private static final Set<PunishmentType> FREEZES = Set.of(PunishmentType.FREEZE);
    private static final Set<PunishmentType> JAILS = Set.of(PunishmentType.JAIL);
    private final ModerationRepository repository;
    private final ConfigurationManager configurations;
    private final PlatformScheduler scheduler;
    private final MessageService messages;
    private java.util.function.Consumer<PunishmentRecord> auditNotifications = record -> { };
    public void auditNotifications(java.util.function.Consumer<PunishmentRecord> notifier) {
        auditNotifications = java.util.Objects.requireNonNull(notifier);
    }

    public PunishmentService(final ModerationRepository repository, final ConfigurationManager configurations,
                             final PlatformScheduler scheduler, final MessageService messages) {
        this.repository = repository;
        this.configurations = configurations;
        this.scheduler = scheduler;
        this.messages = messages;
    }

    public void submit(final CommandSender staff, final OfflinePlayer target, final PunishmentType type,
                       final Duration duration, final String reason, final String evidence,
                       final String commandPermission, final java.util.function.Consumer<PunishmentRecord> success) {
        withRank(staff, target, rank -> {
            require(staff.hasPermission(commandPermission), "Your command permission changed.");
            require(configurations.file(CONFIG).getBoolean("commands."
                    + commandPermission.substring(commandPermission.lastIndexOf('.') + 1), true), "Command was disabled.");
            apply(staff, target, type, duration, reason, evidence, "", rank, null, success);
        });
    }

    public EscalationPolicy.Selection review(final OfflinePlayer target, final String preset) {
        final var config = configurations.file(CONFIG);
        final String path = "punishments." + preset + ".";
        final var selection = EscalationPolicy.select(configurations.file(PunishmentPolicy.FILE), preset,
                PunishmentType.valueOf(config.getString(path + "type", "WARN").toUpperCase(java.util.Locale.ROOT)),
                DurationParser.parse(config.getString(path + "duration", "permanent")).orElseThrow(),
                history(target.getUniqueId()), System.currentTimeMillis());
        return new EscalationPolicy.Selection(selection.type(), selection.duration(), selection.previousOffences(),
                configurations.revision());
    }

    public void submitPreset(final Player staff, final OfflinePlayer target, final String preset,
                             final String evidence, final EscalationPolicy.Selection reviewed,
                             final java.util.function.Consumer<PunishmentRecord> success) {
        withRank(staff, target, rank -> {
            synchronized (this) {
                require(staff.hasPermission("essentialsdx.command.punish"), "Your /punish permission changed.");
                final var config = configurations.file(CONFIG);
                final String path = "punishments." + preset + ".";
                require(config.getBoolean("commands.punish", true) && config.getBoolean(path + "enabled", false),
                        "This punishment preset has been disabled.");
                final String category = config.getString(path + "category", "");
                final var menu = configurations.file("modules/moderation/punish-menu.yml");
                require(menu.getBoolean("categories." + category + ".enabled", true), "Category disabled.");
                for (String permission : List.of(config.getString(path + "permission", ""),
                        menu.getString("categories." + category + ".permission", ""))) {
                    require(permission.isBlank() || staff.hasPermission(permission), "Missing " + permission);
                }
                final List<PunishmentRecord> expectedHistory = history(target.getUniqueId());
                require(reviewed.equals(review(target, preset)),
                        "History or escalation settings changed. Reopen /punish and review again.");
                apply(staff, target, reviewed.type(), reviewed.duration(),
                        config.getString(path + "reason", preset), evidence, preset, rank, expectedHistory, success);
            }
        });
    }

    private synchronized void apply(final CommandSender staff, final OfflinePlayer target,
                                  final PunishmentType type, final Duration duration,
                                  final String reason, final String evidence, final String preset,
                                  final TargetAuthority targetAuthority, final List<PunishmentRecord> expectedHistory,
                                  final java.util.function.Consumer<PunishmentRecord> success) {
        require(configurations.file(CONFIG).getBoolean("enabled", true), "Moderation is disabled.");
        final PunishmentPolicy policy = new PunishmentPolicy(configurations.file(PunishmentPolicy.FILE));
        final var actor = policy.role(staff::hasPermission, staff.isOp(), !(staff instanceof Player));
        final var subject = policy.role(targetAuthority.permissions(), targetAuthority.operator(), false);
        final String denial = policy.denial(staff::hasPermission, actor, subject.power(),
                staff instanceof Player player && player.getUniqueId().equals(target.getUniqueId()),
                type, duration, evidence);
        require(denial == null, denial);
        final long now = System.currentTimeMillis();
        final long durationMillis = duration.toMillis();
        final long expiresAt = durationMillis == 0L ? 0L : Math.addExact(now, durationMillis);
        final PunishmentRecord record = new PunishmentRecord(
                UUID.randomUUID(), target.getUniqueId(), name(target),
                staff instanceof Player player ? player.getUniqueId() : CONSOLE_ID,
                staff.getName(), type,
                reason == null || reason.isBlank() ? configurations.file(CONFIG)
                        .getString("default-reason", "No reason provided") : reason,
                durationMillis, now, expiresAt, targetAuthority.ipHash(), evidence,
                type != PunishmentType.KICK && type != PunishmentType.WARN,
                0L, "", preset, "", "");
        messages.sendRaw(staff, "<gray>Saving punishment <white><reference></white>…</gray>",
                Map.of("reference", record.id()));
        repository.addDurably(record, expectedHistory).whenComplete((saved, failure) -> {
            if (failure == null) {
                // Enforcement does not depend on the issuing staff member remaining online.
                scheduler.runGlobal(() -> enforce(saved, Bukkit.getPlayer(saved.playerId())));
                notifyStaff(saved);
                try { auditNotifications.accept(saved); }
                catch (RuntimeException notificationFailure) {
                    Bukkit.getLogger().warning("EssentialsDX punishment " + saved.id() + " was saved, but its optional notification could not be queued.");
                }
            }
            respond(staff, () -> {
                if (failure == null) success.accept(saved);
                else storageFailure(staff, record.id().toString(), failure);
            });
        });
    }

    public void revoke(final CommandSender staff, final OfflinePlayer target, final Set<PunishmentType> types,
                       final String reason, final String commandPermission,
                       final java.util.function.IntConsumer success) {
        withRank(staff, target, rank -> {
            require(configurations.file(CONFIG).getBoolean("enabled", true), "Moderation is disabled.");
            final String command = types.contains(PunishmentType.FREEZE) ? "unfreeze"
                    : types.contains(PunishmentType.JAIL) ? "unjail" : types.stream().anyMatch(PunishmentType::banLike) ? "unban" : "unmute";
            require(configurations.file(CONFIG).getBoolean("commands." + command, true), "Command was disabled.");
            require(staff.hasPermission(commandPermission) && staff.hasPermission("essentialsdx.punish.action.revoke"),
                    "Missing command permission or essentialsdx.punish.action.revoke");
            final var policy = new PunishmentPolicy(configurations.file(PunishmentPolicy.FILE));
            require(policy.role(staff::hasPermission, staff.isOp(), !(staff instanceof Player)).power()
                    > policy.role(rank.permissions(), rank.operator(), false).power(), "Target rank is protected.");
            require(!configurations.file(PunishmentPolicy.FILE).getBoolean("revocation-reason-required", true)
                    || !reason.isBlank(), "Supply an audit reason after the player name.");
            messages.sendRaw(staff, "<gray>Saving revocation audit…</gray>");
            repository.revokeDurably(target.getUniqueId(), types, staff.getName(),
                    staff instanceof Player p ? p.getUniqueId().toString() : CONSOLE_ID.toString(),
                    reason, System.currentTimeMillis()).whenComplete((changed, failure) -> respond(staff, () -> {
                        if (failure == null) success.accept(changed);
                        else storageFailure(staff, target.getUniqueId().toString(), failure);
                    }));
        });
    }

    private final HistoryClearReviews historyReviews = new HistoryClearReviews();

    public void clearHistory(CommandSender staff, OfflinePlayer target, String reason, String confirmation) {
        withRank(staff, target, rank -> {
            require(configurations.file(CONFIG).getBoolean("enabled", true)
                    && configurations.file(CONFIG).getBoolean("commands.clearhistory", true), "History clearing is disabled.");
            require(staff.hasPermission("essentialsdx.command.clearhistory")
                    && staff.hasPermission("essentialsdx.punish.action.archive"), "Missing clearhistory command or archive action permission.");
            var policy = new PunishmentPolicy(configurations.file(PunishmentPolicy.FILE));
            require(policy.role(staff::hasPermission, staff.isOp(), !(staff instanceof Player)).power()
                    > policy.role(rank.permissions(), rank.operator(), false).power(), "Target rank is protected.");
            UUID actor = staff instanceof Player player ? player.getUniqueId() : CONSOLE_ID;
            require(!actor.equals(target.getUniqueId()), "You cannot archive your own history.");
            if (confirmation == null) {
                require(reason != null && !reason.isBlank() && reason.length() <= 1000
                        && reason.chars().noneMatch(Character::isISOControl), "Supply an audit reason of 1–1000 characters without control characters.");
                var visible = repository.visibleHistory(target.getUniqueId());
                var review = historyReviews.create(actor, target.getUniqueId(), configurations.revision(), reason, visible, System.nanoTime());
                require(!review.selected().isEmpty(), "No inactive records to archive. Active punishments cannot be hidden.");
                messages.send(staff, "moderation.archive-review", Map.of("amount", review.selected().size(), "reason", reason,
                        "player", target.getName() == null ? "<player>" : target.getName(), "token", review.token()));
            } else {
                var review = historyReviews.take(actor, target.getUniqueId(), configurations.revision(), confirmation, System.nanoTime());
                repository.archiveDurably(target.getUniqueId(), review.records(), review.token(), actor, staff.getName(), review.reason(), review.selected())
                        .whenComplete((count, failure) -> respond(staff, () -> {
                            if (failure != null) storageFailure(staff, review.token().toString(), failure);
                            else messages.send(staff, "moderation.archive-saved", Map.of("amount", count, "reference", review.token()));
                        }));
            }
        });
    }

    public List<PunishmentRecord> visibleHistory(UUID player) { return repository.visibleHistory(player); }
    public Optional<HistoryArchive> archiveInfo(UUID punishment) { return repository.archiveInfo(punishment); }

    private void withRank(final CommandSender staff, final OfflinePlayer target,
                          final java.util.function.Consumer<TargetAuthority> action) {
        final var lookup = new java.util.concurrent.CompletableFuture<TargetAuthority>();
        final long revision = configurations.revision();
        final boolean luckPerms = Bukkit.getPluginManager().isPluginEnabled("LuckPerms");
        final Player online = target.getPlayer();
        if (online != null) {
            scheduler.runEntity(online, () -> {
                try {
                    require(online.isOnline(), "Target disconnected; retry after reviewing their rank.");
                    var allowed = new java.util.HashSet<String>();
                    var roles = configurations.file(PunishmentPolicy.FILE).getConfigurationSection("roles");
                    if (roles != null) for (String id : roles.getKeys(false)) {
                        String node = roles.getString(id + ".permission", "essentialsdx.role." + id);
                        if (online.hasPermission(node)) allowed.add(node);
                    }
                    Set<String> snapshot = Set.copyOf(allowed);
                    final boolean operator = online.isOp();
                    final String addressHash = hash(online.getAddress());
                    final long captured = System.nanoTime();
                    if (luckPerms) com.dravorax.essentialsdx.integration.LuckPermsRanks.load(target.getUniqueId()).whenComplete((rank, failure) -> {
                        if (failure != null) lookup.completeExceptionally(failure);
                        else lookup.complete(new TargetAuthority(node -> snapshot.contains(node) || rank.test(node), operator, addressHash, captured));
                    });
                    else lookup.complete(new TargetAuthority(snapshot::contains, operator, addressHash, captured));
                } catch (RuntimeException failure) { lookup.completeExceptionally(failure); }
            }, () -> lookup.completeExceptionally(new IllegalStateException("Target unavailable")));
        } else if (luckPerms) {
            // OfflinePlayer is not an entity; online permission providers are only called above on the owner.
            boolean operator = target.isOp();
            com.dravorax.essentialsdx.integration.LuckPermsRanks.load(target.getUniqueId()).whenComplete((rank, failure) -> {
                if (failure != null) lookup.completeExceptionally(failure);
                else lookup.complete(new TargetAuthority(rank, operator, "", System.nanoTime()));
            });
        } else if (!(staff instanceof Player)) {
            lookup.complete(new TargetAuthority(permission -> false, target.isOp(), "", System.nanoTime()));
        } else lookup.completeExceptionally(new IllegalStateException("Offline rank checks require LuckPerms"));
        lookup.orTimeout(10, java.util.concurrent.TimeUnit.SECONDS).whenComplete((rank, failure) -> {
            final Runnable commit = () -> {
                if (failure != null) {
                    messages.send(staff, "moderation.denied", Map.of("problem", "Rank lookup failed; no punishment applied."));
                    return;
                }
                try {
                    require(configurations.revision() == revision, "Configuration changed. Review and retry.");
                    require(System.nanoTime() - rank.capturedAt() <= java.util.concurrent.TimeUnit.SECONDS.toNanos(1),
                            "Rank check expired. Review and retry.");
                    action.accept(rank);
                }
                catch (ModerationDeniedException denied) {
                    messages.send(staff, "moderation.denied", Map.of("problem", denied.getMessage()));
                }
            };
            if (staff instanceof Player player) scheduler.runEntity(player, () -> {
                if (player.isOnline()) commit.run();
            }, () -> { });
            else scheduler.runGlobal(commit);
        });
    }

    private record TargetAuthority(java.util.function.Predicate<String> permissions, boolean operator,
                                   String ipHash, long capturedAt) { }

    private void respond(CommandSender sender, Runnable action) {
        if (sender instanceof Player player) scheduler.runEntity(player, () -> {
            if (player.isOnline()) action.run();
        }, () -> { });
        else scheduler.runGlobal(action);
    }

    private void storageFailure(CommandSender sender, String reference, Throwable failure) {
        Throwable cause = failure instanceof java.util.concurrent.CompletionException ? failure.getCause() : failure;
        String problem = cause instanceof ModerationDeniedException ? cause.getMessage()
                : "Save was not confirmed. Do not repeat blindly. Ask the owner to review moderation storage and restart. Reference: " + reference;
        messages.send(sender, "moderation.denied", Map.of("problem", problem));
        if (!(cause instanceof ModerationDeniedException))
            Bukkit.getLogger().log(java.util.logging.Level.SEVERE, "EssentialsDX moderation persistence reference " + reference, cause);
    }

    private static void require(final boolean condition, final String problem) {
        if (!condition) throw new ModerationDeniedException(problem);
    }

    public Optional<PunishmentRecord> activeBan(final UUID playerId) {
        return enabled() ? repository.active(playerId, BANS, System.currentTimeMillis()) : Optional.empty();
    }

    public Optional<PunishmentRecord> activeMute(final UUID playerId) {
        return enabled() ? repository.active(playerId, MUTES, System.currentTimeMillis()) : Optional.empty();
    }

    public boolean frozen(final UUID playerId) {
        return enabled() && repository.active(playerId, FREEZES, System.currentTimeMillis()).isPresent();
    }

    public boolean jailed(final UUID playerId) {
        return enabled() && repository.active(playerId, JAILS, System.currentTimeMillis()).isPresent();
    }

    /** Same policy for platform events and plugin travel that may not emit those events. */
    public String teleportRestriction(final UUID playerId) {
        final var config = configurations.file(CONFIG);
        if (!config.getBoolean("enabled", true)) return null;
        if (config.getBoolean("prevent-frozen-movement", true) && frozen(playerId)) return "moderation.frozen";
        if (config.getBoolean("prevent-jailed-teleports", true) && jailed(playerId)) return "moderation.jailed";
        return null;
    }

    private boolean enabled() {
        return configurations.file(CONFIG).getBoolean("enabled", true);
    }

    public List<PunishmentRecord> history(final UUID playerId) {
        return repository.history(playerId);
    }

    public int activeCount() {
        return repository.activeCount();
    }

    public String appealReference(final PunishmentRecord record) {
        final String url = configurations.file(PunishmentPolicy.FILE).getString("appeal-url", "");
        return record.id() + (url.isBlank() ? "" : " · " + url.replace("{id}", record.id().toString()));
    }

    public static Set<PunishmentType> bans() {
        return EnumSet.copyOf(BANS);
    }

    public static Set<PunishmentType> mutes() {
        return EnumSet.copyOf(MUTES);
    }

    private void enforce(final PunishmentRecord record, final Player online) {
        if (online == null || !(record.type().banLike() || record.type() == PunishmentType.KICK)) {
            return;
        }
        scheduler.runEntity(online, () -> {
            if (!enabled() || !online.isOnline() || record.type().banLike() && activeBan(record.playerId()).isEmpty()) return;
            online.kickPlayer(messages.legacy(
                record.type() == PunishmentType.KICK
                        ? "<red>You were removed from the server.</red><newline><gray><reason></gray><newline><gray>Appeal reference: <appeal></gray>"
                        : "<red>You are banned from this server.</red><newline><gray><reason></gray><newline><gray>Appeal reference: <appeal></gray>",
                Map.of("reason", record.reason(), "appeal", appealReference(record))));
        }, () -> { });
    }

    private void notifyStaff(final PunishmentRecord record) {
        if (!configurations.file(CONFIG).getBoolean("notify-staff", true)) {
            return;
        }
        scheduler.runGlobal(() -> {
          for (final Player viewer : Bukkit.getOnlinePlayers()) {
                scheduler.runEntity(viewer, () -> {
                  if (viewer.isOnline() && viewer.hasPermission("essentialsdx.moderation.notify")) messages.send(viewer, "moderation.staff-notify", Map.of(
                        "staff", record.staffName(), "player", record.playerName(),
                        "type", record.type().name(), "reason", record.reason(),
                        "duration", DurationParser.describe(record.durationMillis())));
                }, () -> { });
          }
        });
    }

    private String hash(final InetSocketAddress address) {
        if (address == null || address.getAddress() == null) {
            return "";
        }
        try {
            final MessageDigest digest = MessageDigest.getInstance("SHA-256");
            final String salt = configurations.file(CONFIG).getString("ip-hash-salt", "CHANGE-ME");
            digest.update(salt.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest.digest(address.getAddress().getAddress()));
        } catch (final NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    private static String name(final OfflinePlayer player) {
        return player.getName() == null ? player.getUniqueId().toString() : player.getName();
    }
}
