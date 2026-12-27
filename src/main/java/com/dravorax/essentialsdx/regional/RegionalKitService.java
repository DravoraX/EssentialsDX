package com.dravorax.essentialsdx.regional;

import com.dravora.multiregion.api.player.FencedPlayerWrite;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.economy.MoneyAmounts;
import com.dravorax.essentialsdx.kits.KitActions;
import com.dravorax.essentialsdx.kits.KitCatalog;
import com.dravorax.essentialsdx.kits.KitCommandRewards;
import com.dravorax.essentialsdx.kits.KitItems;
import com.dravorax.essentialsdx.kits.storage.KitLedger;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import com.dravorax.essentialsdx.storage.PlayerDataCheckpoint;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.logging.Logger;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;

/** PostgreSQL owns grants and overflow. Native delivery is finalized only with an origin worker save receipt. */
final class RegionalKitService implements KitActions, AutoCloseable {
    static final String RECEIPT = "regional_kit_delivery_v1";
    static final String EXPERIENCE_RECEIPT = "regional_kit_experience_v1";
    private static final NamespacedKey RECEIPT_KEY = new NamespacedKey("essentialsdx", RECEIPT);
    private static final NamespacedKey EXPERIENCE_KEY = new NamespacedKey("essentialsdx", EXPERIENCE_RECEIPT);
    private static final long WRITE_WINDOW = TimeUnit.SECONDS.toNanos(2);
    private final ConfigurationManager configs;
    private final KitCatalog catalog;
    private final PlatformScheduler scheduler;
    private final MessageService messages;
    private final RegionalKitStore store;
    private final RegionalKitStore.CatalogVersion version;
    private final boolean experienceEnabled;
    private final boolean starterEnabled;
    private final RegionalEconomy economy;
    private final PlayerWriteQueue writes;
    private final PlayerDataCheckpoint checkpoint;
    private final Function<UUID, Optional<FencedPlayerWrite>> authority;
    private final Function<UUID, Object> session;
    private final Predicate<Player> admitted;
    private final Logger logger;
    private final Map<UUID, Operation> busy = new ConcurrentHashMap<>();
    private final Semaphore capacity = new Semaphore(64);
    private volatile boolean closed;

    private static final class Operation {
        final Player player;
        final UUID id;
        final FencedPlayerWrite lease;
        final Object generation;
        final boolean starter;
        Player reconnect;

        Operation(Player player, FencedPlayerWrite lease, Object generation, boolean starter) {
            this.player = player;
            this.id = player.getUniqueId();
            this.lease = lease;
            this.generation = generation;
            this.starter = starter;
        }
    }

    private record Delivery(UUID receipt, Path file, long revision, ItemStack[] before, KitItems.Plan plan,
                            List<RegionalKitStore.Change> changes, int unfinished) { }

    RegionalKitService(ConfigurationManager configs, KitCatalog catalog, PlatformScheduler scheduler,
                       MessageService messages, RegionalKitStore store, RegionalKitStore.CatalogVersion version,
                       boolean experienceEnabled, RegionalEconomy economy, PlayerWriteQueue writes, PlayerDataCheckpoint checkpoint,
                       Function<UUID, Optional<FencedPlayerWrite>> authority, Function<UUID, Object> session,
                       Predicate<Player> admitted, Logger logger) {
        this.configs = configs;
        this.catalog = catalog;
        this.scheduler = scheduler;
        this.messages = messages;
        this.store = store;
        this.version = version;
        this.experienceEnabled = experienceEnabled;
        this.starterEnabled = RegionalStarterSupplies.enabled(configs);
        this.economy = economy;
        this.writes = writes;
        this.checkpoint = checkpoint;
        this.authority = authority;
        this.session = session;
        this.admitted = admitted;
        this.logger = logger;
    }

    boolean enabled() { return version != null && !closed; }
    boolean supportsUpgrade(KitCatalog.Tier tier) { return tier.upgradeLevels() == 0 || experienceEnabled; }
    boolean busy(UUID player) { return busy.containsKey(player); }

    @Override public void tell(Player player, String key) { tell(player, key, Map.of()); }

    @Override public void tell(Player player, String key, Map<String, ?> values) {
        var file = configs.file(KitCatalog.MESSAGES);
        messages.sendRaw(player, file.getString("prefix", "<aqua>Kits</aqua> ")
                + file.getString(key, "<red>Kit action unavailable. Contact an administrator.</red>"), values);
    }

    @Override public List<KitItems.Stack> items(Player player, KitCatalog.Kit kit, int tier) {
        return KitItems.forTier(configs, player, kit, tier);
    }

    @Override public void snapshot(Player player, Consumer<KitLedger.PlayerSnapshot> ready) {
        if (!enabled() || !player.hasPermission("essentialsdx.command.kit")) return;
        var source = player.getOpenInventory().getTopInventory();
        var operation = begin(player, true);
        if (operation == null) return;
        submit(operation, () -> store.snapshot(operation.id), state -> {
            boolean sameView = current(operation) && enabled() && player.hasPermission("essentialsdx.command.kit")
                    && player.getOpenInventory().getTopInventory() == source;
            end(operation);
            if (sameView) ready.accept(state);
        }, failure -> fail(operation, null, failure), () -> end(operation));
    }

    @Override public void grant(Player player, String id, boolean upgrade, long revision, int reviewedTier) {
        var kit = catalog.find(id).orElse(null);
        if (!grantAllowed(player, kit, upgrade, revision)) { tell(player, "changed"); return; }
        var next = kit.tiers().get(reviewedTier + 1);
        if (upgrade && next == null) { tell(player, "maximum-tier"); return; }
        if (upgrade && !supportsUpgrade(next)) { tell(player, "regional-xp"); return; }
        if (upgrade && next.upgradeLevels() > 0) {
            if (next.upgradeMoney().signum() != 0) { tell(player, "invalid-price"); return; }
            upgradeExperience(player, kit, revision, reviewedTier, next.upgradeLevels());
            return;
        }
        if (!upgrade && hasCommandRewards(id)) { tell(player, "regional-rewards"); return; }

        BigDecimal price = upgrade ? next.upgradeMoney() : kit.price();
        if (price.signum() > 0 && !configs.file(RegionalEconomy.FILE).getBoolean("enabled", true)) {
            tell(player, "economy-disabled");
            return;
        }
        try {
            MoneyAmounts.normalize(price, configs.file(RegionalEconomy.FILE).getInt("decimal-places", 2), RoundingMode.UNNECESSARY);
        } catch (IllegalArgumentException | ArithmeticException invalid) {
            tell(player, "invalid-price");
            return;
        }
        var operation = begin(player, true);
        if (operation == null) return;
        var reference = UUID.randomUUID();
        try {
            var stacks = upgrade ? List.<KitLedger.Payload>of() : items(player, kit, reviewedTier).stream()
                    .map(RegionalKitService::payload).toList();
            if (!grantAllowed(player, kit, upgrade, revision) || !current(operation)) {
                end(operation);
                tell(player, "changed");
                return;
            }
            var fresh = fresh(operation, revision);
            var charge = price.signum() == 0 ? null : economy.kitCharge(operation.id, player.getName());
            var grant = upgrade ? null : new RegionalKitStore.Grant(reference, operation.id, id, reviewedTier,
                    kit.cooldownSeconds() * 1_000, kit.claimLimit(),
                    configs.file(KitCatalog.CONFIG).getInt("overflow.max-stacks", 216), stacks, version, price);
            tell(player, "processing");
            submit(operation, () -> {
                if (upgrade) {
                    store.upgrade(reference, operation.id, id, reviewedTier, version, price, operation.lease, fresh, charge);
                } else store.grant(grant, operation.lease, fresh, charge);
                return null;
            }, ignored -> {
                end(operation);
                if (!currentSession(operation)) return;
                tell(player, upgrade ? "upgraded" : "queued");
                messages.sound(player, "success", 0.45f, 1.25f);
                if (!upgrade && claimAllowed(player)) claim(player);
            }, failure -> fail(operation, reference, failure), () -> end(operation));
        } catch (RuntimeException invalid) {
            end(operation);
            tell(player, "failed");
        }
    }

    private void upgradeExperience(Player player, KitCatalog.Kit kit, long revision, int reviewedTier, int levels) {
        if (player.getLevel() < levels) { tell(player, "levels", Map.of("levels", levels)); return; }
        final Path file;
        try {
            file = checkpoint.file(player);
        } catch (RuntimeException unavailable) {
            tell(player, "failed");
            return;
        }
        var operation = begin(player, true);
        if (operation == null) return;
        var receipt = UUID.randomUUID();
        var fresh = fresh(operation, revision);
        tell(player, "processing");
        submit(operation, () -> {
            store.prepareExperience(operation.id, receipt, kit.id(), reviewedTier, levels, version, operation.lease, fresh);
            return null;
        }, ignored -> debitExperience(operation, receipt, file, kit, revision, levels),
                failure -> fail(operation, receipt, failure), () -> cancelUnstarted(operation, receipt));
    }

    private void debitExperience(Operation operation, UUID receipt, Path file, KitCatalog.Kit kit,
                                 long revision, int levels) {
        var player = operation.player;
        final int before;
        try {
            before = player.getLevel();
            if (before < levels || !grantAllowed(player, kit, true, revision) || !current(operation)) {
                cancelUnstarted(operation, receipt);
                return;
            }
        } catch (RuntimeException unavailable) {
            cancelUnstarted(operation, receipt);
            return;
        }
        try {
            player.giveExpLevels(-levels);
            if (player.getLevel() != before - levels)
                throw new IllegalStateException("Native XP debit changed before checkpoint");
            checkpoint.markAndSave(player, EXPERIENCE_RECEIPT, receipt);
            verify(operation, receipt, file, RegionalKitStore.NativeKind.EXPERIENCE, () -> tell(player, "upgraded"));
        } catch (RuntimeException uncertain) {
            fail(operation, receipt, uncertain);
        }
    }

    @Override public void claim(Player player) {
        if (!claimAllowed(player)) { tell(player, "no-permission"); return; }
        var operation = begin(player, true);
        if (operation == null) return;
        submit(operation, () -> store.queued(operation.id, KitLedger.MAX_KIT_ITEMS),
                rows -> planDelivery(operation, rows), failure -> fail(operation, null, failure), () -> end(operation));
    }

    /** Automatic item delivery is independent of the public kit catalog and permissions. */
    void starter(Player player) {
        if (!starterAllowed(player)) return;
        Object generation = session.apply(player.getUniqueId());
        if (generation != null) starter(player, generation);
    }

    private void starter(Player player, Object generation) {
        if (!starterAllowed(player) || !generation.equals(session.apply(player.getUniqueId()))) return;
        var operation = begin(player, false, true);
        if (operation == null) {
            retryStarter(player, generation);
            return;
        }
        submit(operation, () -> store.starterQueued(operation.id), rows -> {
            if (rows.isEmpty()) {
                end(operation);
                retryStarter(operation);
            } else {
                planDelivery(operation, rows.orElseThrow());
            }
        }, failure -> fail(operation, null, failure), () -> end(operation));
    }

    private void retryStarter(Operation operation) {
        if (currentSession(operation)) retryStarter(operation.player, operation.generation);
    }

    private void retryStarter(Player player, Object generation) {
        if (starterAllowed(player)) {
            scheduler.runLaterEntity(player, () -> starter(player, generation), () -> { }, 400L);
        }
    }

    private void planDelivery(Operation operation, List<RegionalKitStore.Queued> rows) {
        var player = operation.player;
        if (!deliveryAllowed(operation) || !current(operation)) { end(operation); return; }
        if (rows.isEmpty()) {
            end(operation);
            if (!operation.starter) tell(player, "empty-vault");
            return;
        }
        final Delivery delivery;
        try {
            var before = KitItems.snapshot(player.getInventory());
            var loadout = rows.stream().map(row -> decode(row.payload())).toList();
            var remaining = new ArrayList<Integer>(rows.size());
            var plan = KitItems.plan(before, loadout, !operation.starter
                    && configs.file(KitCatalog.CONFIG).getBoolean("overflow.auto-equip", true), remaining::add);
            if (plan.delivered() == 0) {
                end(operation);
                if (operation.starter) retryStarter(operation);
                else tell(player, "space");
                return;
            }
            var changes = new ArrayList<RegionalKitStore.Change>();
            for (int index = 0; index < rows.size(); index++) {
                var stack = loadout.get(index).item();
                int left = remaining.get(index);
                if (left == stack.getAmount()) continue;
                stack.setAmount(left);
                changes.add(new RegionalKitStore.Change(rows.get(index),
                        left == 0 ? null : payload(new KitItems.Stack(loadout.get(index).slot(), stack))));
            }
            delivery = new Delivery(UUID.randomUUID(), checkpoint.file(player), configs.revision(), before, plan,
                    List.copyOf(changes), plan.leftovers().size());
        } catch (RuntimeException invalid) {
            if (operation.starter) fail(operation, null, invalid);
            else { end(operation); tell(player, "failed"); }
            return;
        }
        if (!deliveryAllowed(operation) || !current(operation)) { end(operation); return; }
        var fresh = fresh(operation, delivery.revision());
        submit(operation, () -> {
            if (operation.starter) store.prepareStarter(operation.id, delivery.receipt(), delivery.changes(), operation.lease, fresh);
            else store.prepare(operation.id, delivery.receipt(), delivery.changes(), version, operation.lease, fresh);
            return null;
        }, ignored -> applyDelivery(operation, delivery), failure -> fail(operation, delivery.receipt(), failure),
                () -> cancelUnstarted(operation, delivery.receipt()));
    }

    private void applyDelivery(Operation operation, Delivery delivery) {
        var player = operation.player;
        try {
            if (!deliveryAllowed(operation) || !current(operation) || configs.revision() != delivery.revision()
                    || !Arrays.equals(delivery.before(), KitItems.snapshot(player.getInventory()))) {
                cancelUnstarted(operation, delivery.receipt());
                return;
            }
        } catch (RuntimeException invalid) {
            cancelUnstarted(operation, delivery.receipt());
            return;
        }
        try {
            KitItems.apply(player.getInventory(), delivery.plan());
            checkpoint.markAndSave(player, RECEIPT, delivery.receipt());
            verify(operation, delivery.receipt(), delivery.file(), RegionalKitStore.NativeKind.DELIVERY, () -> {
                if (operation.starter) {
                    if (delivery.unfinished() > 0) {
                        messages.sendRaw(player, "<green>Your starter supplies have begun arriving. Remaining items will arrive when you have space.</green>");
                        retryStarter(operation);
                    } else messages.sendRaw(player, "<green>Your first-join starter supplies have been delivered. Enjoy your adventure!</green>");
                } else tell(player, "delivered", Map.of("items", delivery.plan().delivered(), "remaining", delivery.unfinished()));
            });
        } catch (RuntimeException uncertain) {
            fail(operation, delivery.receipt(), uncertain);
        }
    }

    private void cancelUnstarted(Operation operation, UUID receipt) {
        submit(operation, () -> {
            store.cancelUnstarted(operation.id, receipt, operation.lease);
            return null;
        }, ignored -> {
            end(operation);
            if (operation.starter) retryStarter(operation);
            else tell(operation.player, "changed");
        }, failure -> fail(operation, receipt, failure), () -> end(operation));
    }

    void reconcile(Player player) {
        UUID items = receipt(player, RECEIPT_KEY);
        UUID xp = receipt(player, EXPERIENCE_KEY);
        if (items == null && xp == null) return;
        UUID displayed = items == null ? xp : items;
        var previous = busy.get(player.getUniqueId());
        if (previous != null && previous.player != player) {
            synchronized (previous) {
                if (busy.get(previous.id) == previous) {
                    previous.reconnect = player;
                    return;
                }
            }
        }
        var operation = begin(player, false);
        if (operation == null) return;
        try {
            var file = checkpoint.file(player);
            submit(operation, () -> store.pending(operation.id).filter(pending ->
                            pending.operation().equals(pending.kind() == RegionalKitStore.NativeKind.EXPERIENCE ? xp : items)
                                    && pending.worker().equals(operation.lease.serverId())),
                    found -> {
                        if (found.isPresent() && current(operation)) {
                            var pending = found.orElseThrow();
                            verify(operation, pending.operation(), file, pending.kind(), () -> tell(player,
                                    pending.kind() == RegionalKitStore.NativeKind.EXPERIENCE ? "regional-xp-recovered" : "regional-recovered"));
                        } else end(operation);
                    }, failure -> fail(operation, displayed, failure), () -> end(operation));
        } catch (RuntimeException unavailable) {
            fail(operation, displayed, unavailable);
        }
    }

    private static UUID receipt(Player player, NamespacedKey key) {
        try {
            String encoded = player.getPersistentDataContainer().get(key, PersistentDataType.STRING);
            return encoded == null ? null : UUID.fromString(encoded);
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }

    private void verify(Operation operation, UUID receipt, Path file, RegionalKitStore.NativeKind kind, Runnable success) {
        boolean xp = kind == RegionalKitStore.NativeKind.EXPERIENCE;
        String key = xp ? EXPERIENCE_RECEIPT : RECEIPT;
        checkpoint.verify(file, key, receipt).whenComplete((saved, failure) -> {
            if (failure != null || !Boolean.TRUE.equals(saved)) {
                scheduler.runEntity(operation.player, () -> fail(operation, receipt, failure), () -> end(operation));
                return;
            }
            submit(operation, () -> {
                if (xp) store.confirmExperience(operation.id, receipt, operation.lease, () -> current(operation));
                else store.confirm(operation.id, receipt, operation.lease, () -> current(operation));
                return null;
            }, ignored -> {
                end(operation);
                if (!currentSession(operation)) return;
                checkpoint.clearLater(operation.player, key, receipt);
                success.run();
                messages.sound(operation.player, "success", 0.45f, 1.25f);
            }, problem -> fail(operation, receipt, problem), () -> end(operation));
        });
    }

    @Override public void review(Player player, UUID target) {
        if (!player.hasPermission("essentialsdx.kits.review")) { tell(player, "no-permission"); return; }
        var operation = begin(player, true);
        if (operation == null) return;
        submit(operation, () -> store.pending(target), pending -> {
            boolean mayRead = current(operation) && player.hasPermission("essentialsdx.command.kit")
                    && player.hasPermission("essentialsdx.kits.review");
            end(operation);
            if (!mayRead) return;
            if (pending.isEmpty()) tell(player, "review-empty", Map.of("player", target));
            else {
                var record = pending.orElseThrow();
                tell(player, "regional-review-entry", Map.of("reference", record.operation(), "worker", record.worker(),
                        "session", record.session(), "token", record.token(), "kind",
                        record.kind() == RegionalKitStore.NativeKind.EXPERIENCE ? "XP upgrade" : "Inventory delivery"));
            }
        }, failure -> fail(operation, null, failure), () -> end(operation));
    }

    private boolean hasCommandRewards(String id) {
        var file = configs.file(KitCommandRewards.FILE);
        return file.getBoolean("enabled", false) && !file.getMapList("kits." + id + ".commands").isEmpty();
    }

    private boolean grantAllowed(Player player, KitCatalog.Kit kit, boolean upgrade, long revision) {
        return enabled() && kit != null && kit.revision() == revision && configs.revision() == revision
                && player.isOnline() && admitted.test(player) && catalog.commandEnabled("kit") && catalog.allowed(player, kit)
                && (!upgrade || player.hasPermission("essentialsdx.kits.upgrade"));
    }

    private boolean claimAllowed(Player player) {
        return enabled() && player.isOnline() && admitted.test(player) && catalog.commandEnabled("kit")
                && player.hasPermission("essentialsdx.command.kit") && player.hasPermission("essentialsdx.kits.claim");
    }

    private boolean starterAllowed(Player player) {
        return starterEnabled && !closed && player.isOnline() && admitted.test(player);
    }

    private boolean deliveryAllowed(Operation operation) {
        return operation.starter ? starterAllowed(operation.player) : claimAllowed(operation.player);
    }

    private Operation begin(Player player, boolean feedback) {
        return begin(player, feedback, false);
    }

    private Operation begin(Player player, boolean feedback, boolean starter) {
        if (closed || !player.isOnline() || !admitted.test(player)) return null;
        UUID id = player.getUniqueId();
        final FencedPlayerWrite lease;
        final Object generation;
        try {
            lease = authority.apply(id).orElse(null);
            generation = session.apply(id);
        } catch (RuntimeException | LinkageError unavailable) {
            if (feedback) tell(player, "changed");
            return null;
        }
        if (lease == null || generation == null) {
            if (feedback) tell(player, "changed");
            return null;
        }
        var operation = new Operation(player, lease, generation, starter);
        if (capacity.tryAcquire()) {
            if (busy.putIfAbsent(id, operation) == null) return operation;
            capacity.release();
        }
        if (feedback) tell(player, "busy");
        return null;
    }

    private boolean currentSession(Operation operation) {
        try {
            return !closed && operation.generation.equals(session.apply(operation.id))
                    && authority.apply(operation.id).filter(operation.lease::equals).isPresent();
        } catch (RuntimeException | LinkageError unavailable) {
            return false;
        }
    }

    private boolean current(Operation operation) {
        return busy.get(operation.id) == operation && currentSession(operation);
    }

    private BooleanSupplier fresh(Operation operation, long revision) {
        long captured = System.nanoTime();
        return () -> System.nanoTime() - captured < WRITE_WINDOW && configs.revision() == revision && current(operation);
    }

    private <T> void submit(Operation operation, Supplier<T> work, Consumer<T> reply, Consumer<Throwable> failure, Runnable retired) {
        writes.submit(operation.id, work).whenComplete((value, problem) -> scheduler.runEntity(operation.player, () -> {
            try {
                if (problem == null) reply.accept(value);
                else failure.accept(problem);
            } catch (RuntimeException callbackFailure) {
                fail(operation, null, callbackFailure);
            }
        }, retired));
    }

    private void fail(Operation operation, UUID receipt, Throwable failure) {
        end(operation);
        if (closed) return;
        if (operation.starter) {
            if (receipt == null || failure instanceof RegionalKitStore.Rejected) {
                retryStarter(operation);
            } else {
                logger.warning("Starter supply delivery " + receipt + " needs review ("
                        + (failure == null ? "saved receipt unavailable" : failure.getClass().getSimpleName()) + ").");
                messages.sendRaw(operation.player, "<yellow>Your starter supplies are awaiting a delivery review.</yellow>");
            }
            return;
        }
        if (failure instanceof RegionalKitStore.Rejected rejected) {
            String key = switch (rejected.reason()) {
                case COOLDOWN -> "cooldown";
                case CAPACITY -> "capacity";
                case BUSY -> "pending-review";
                case CLAIM_LIMIT -> "claim-limit";
                case FUNDS -> "not-charged";
                case CATALOG -> "regional-catalog-changed";
                case STATE, TIER -> "changed";
            };
            tell(operation.player, key);
        } else if (receipt != null) {
            logger.warning("Regional kit operation " + receipt + " needs review ("
                    + (failure == null ? "saved receipt unavailable" : failure.getClass().getSimpleName()) + ").");
            tell(operation.player, "review", Map.of("reference", receipt));
        } else tell(operation.player, "failed");
    }

    private void end(Operation operation) {
        final Player reconnect;
        synchronized (operation) {
            if (!busy.remove(operation.id, operation)) return;
            reconnect = operation.reconnect;
            operation.reconnect = null;
            capacity.release();
        }
        if (!closed && reconnect != null) scheduler.runEntity(reconnect, () -> reconcile(reconnect), () -> { });
    }

    private static KitLedger.Payload payload(KitItems.Stack item) {
        return new KitLedger.Payload(item.slot(), Base64.getDecoder().decode(KitItems.encode(item.item())));
    }

    private static KitItems.Stack decode(KitLedger.Payload payload) {
        return new KitItems.Stack(payload.slot(), KitItems.decode(Base64.getEncoder().encodeToString(payload.bytes())));
    }

    @Override public void close() {
        closed = true;
        busy.values().forEach(this::end);
    }
}
