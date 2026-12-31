package com.dravorax.essentialsdx.kits;

import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.economy.EconomyService;
import com.dravorax.essentialsdx.economy.MoneyAmounts;
import com.dravorax.essentialsdx.kits.storage.KitLedger;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import com.dravorax.essentialsdx.storage.PlayerDataCheckpoint;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.file.Path;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.logging.Logger;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.persistence.PersistentDataType;

/** Durable intents surround provider money and native player data; neither is crash-atomic with JDBC. */
public final class KitService implements Listener, KitActions {
    private static final String CHECKPOINT_NAMESPACE = "essentialsdx";
    private static final String XP_RECEIPT = "kit_xp_receipt";
    private static final String DELIVERY_RECEIPT = "kit_delivery_receipt";
    private final KitLedger ledger;
    private final KitCatalog catalog;
    private final ConfigurationManager configs;
    private final PlatformScheduler scheduler;
    private final EconomyService economy;
    private final MessageService messages;
    private final Logger logger;
    private final KitCommandRewards rewards;
    private final PlayerDataCheckpoint checkpoint;
    private final Map<UUID, Operation> busy = new ConcurrentHashMap<>();
    private final Semaphore capacity = new Semaphore(64);
    private final AtomicBoolean closed = new AtomicBoolean();

    /** Identity, not just UUID, prevents a stale callback from unlocking a newer operation. */
    private static final class Operation {
        private final UUID player;
        private Operation(UUID player) { this.player = player; }
    }

    public KitService(KitLedger ledger, KitCatalog catalog, ConfigurationManager configs, PlatformScheduler scheduler,
                      EconomyService economy, MessageService messages, Logger logger, PlayerDataCheckpoint checkpoint) {
        this.ledger = ledger; this.catalog = catalog; this.configs = configs; this.scheduler = scheduler;
        this.economy = economy; this.messages = messages; this.logger = logger;
        this.rewards = new KitCommandRewards(ledger, catalog, configs, scheduler, logger);
        this.checkpoint = Objects.requireNonNull(checkpoint, "checkpoint");
    }
    public KitCommandRewards commandRewards() { return rewards; }
    public boolean busy(UUID player) { return busy.containsKey(player); }
    public void stop() { closed.set(true); rewards.close(); busy.values().forEach(this::end); }
    public void tell(Player player, String key, Map<String, ?> values) {
        messages.sendRaw(player, configs.file(KitCatalog.MESSAGES).getString("prefix", "<orange>Kits</orange> <dark_gray>»</dark_gray> ")
                + configs.file(KitCatalog.MESSAGES).getString(key, "<red>Kit action unavailable. Contact an administrator.</red>"), values);
    }
    public void tell(Player player, String key) { tell(player, key, Map.of()); }
    private Operation begin(Player player) {
        var operation = tryBegin(player.getUniqueId());
        if (operation == null && !closed.get()) tell(player, "busy");
        return operation;
    }
    private Operation tryBegin(UUID player) {
        var operation = new Operation(player);
        if (closed.get() || !capacity.tryAcquire()) return null;
        if (busy.putIfAbsent(player, operation) != null) { capacity.release(); return null; }
        if (closed.get()) { end(operation); return null; }
        return operation;
    }
    private void end(Operation operation) { if (busy.remove(operation.player, operation)) capacity.release(); }
    private void finish(Player player, Operation operation, String key, Map<String, ?> values) {
        end(operation);
        scheduler.runEntity(player, () -> { if (!closed.get()) tell(player, key, values); }, () -> { });
    }
    @FunctionalInterface private interface Checked { void run() throws Exception; }
    private void async(Player player, Operation operation, String reference, Checked action) {
        try {
            scheduler.runAsync(() -> {
                try { action.run(); }
                catch (Exception failure) {
                    if (reference != null) markReview(reference, failure);
                    logger.warning("Kit operation " + Objects.toString(reference, "not started") + ": " + failure.getClass().getSimpleName());
                    finish(player, operation, reference == null ? rejectionKey(failure) : "review", Map.of("reference", Objects.toString(reference, "none")));
                }
            }, () -> interrupted(operation, reference));
        } catch (RuntimeException failure) { interrupted(operation, reference); }
    }
    private static String rejectionKey(Exception failure) {
        if (failure instanceof KitLedger.RejectedException rejected) return switch (rejected.reason()) {
            case COOLDOWN -> "cooldown";
            case CLAIM_LIMIT -> "claim-limit";
            case CAPACITY -> "capacity";
            case BUSY -> "pending-review";
            case TIER, STATE -> "changed";
        };
        return "failed";
    }
    private void interrupted(Operation operation, String reference) {
        end(operation);
        if (reference != null) logger.warning("Kit operation " + reference
                + " did not finish before scheduler shutdown; its durable intent requires inspection after restart.");
    }
    private void owner(Player player, Runnable action, Runnable failed) {
        try {
            scheduler.runEntity(player, () -> {
                try { action.run(); }
                catch (RuntimeException failure) {
                    logger.warning("Kit callback failed: " + failure.getClass().getSimpleName());
                    failed.run();
                }
            }, failed);
        } catch (RuntimeException failure) { failed.run(); }
    }
    private void markReview(String id, Exception failure) {
        String location = failure.getStackTrace().length == 0 ? "unknown" : failure.getStackTrace()[0].toString();
        markReview(id, failure.getClass().getSimpleName() + " at " + location);
    }

    private void markReview(String id, String reason) {
        logger.warning("Kit reference " + id + " held: " + reason);
        try { ledger.markReview(id, reason); }
        catch (Exception ignored) { logger.severe("Kit operation " + id + " has an uncertain checkpoint; inspect on restart."); }
    }

    public void snapshot(Player player, Consumer<KitLedger.PlayerSnapshot> ready) {
        Operation operation = begin(player);
        if (operation == null) return;
        try {
            var source = player.getOpenInventory().getTopInventory();
            async(player, operation, null, () -> {
                var snapshot = ledger.snapshot(operation.player);
                owner(player, () -> {
                    end(operation);
                    if (!closed.get() && player.isOnline() && player.getOpenInventory().getTopInventory() == source) ready.accept(snapshot);
                }, () -> end(operation));
            });
        } catch (RuntimeException failure) { finish(player, operation, "failed", Map.of()); }
    }

    public List<KitItems.Stack> items(Player player, KitCatalog.Kit kit, int tier) {
        return KitItems.forTier(configs, player, kit, tier);
    }
    private List<KitLedger.Payload> payloads(List<KitItems.Stack> items) {
        return items.stream().map(item -> new KitLedger.Payload(item.slot(), Base64.getDecoder().decode(KitItems.encode(item.item())))).toList();
    }
    private List<KitItems.Stack> decode(List<KitLedger.Payload> payloads) {
        return payloads.stream().map(item -> new KitItems.Stack(item.slot(), KitItems.decode(Base64.getEncoder().encodeToString(item.bytes())))).toList();
    }
    private boolean allowed(Player player, KitCatalog.Kit kit, boolean upgrade, long revision) {
        return !closed.get() && player.isOnline() && catalog.allowed(player, kit) && catalog.commandEnabled("kit")
                && configs.revision() == revision && kit.revision() == revision
                && (!upgrade || player.hasPermission("essentialsdx.kits.upgrade"));
    }

    public void grant(Player player, String id, boolean upgrade, long reviewedRevision, int reviewedTier) {
        Operation operation = begin(player);
        if (operation == null) return;
        async(player, operation, null, () -> {
            var state = ledger.snapshot(operation.player);
            owner(player, () -> {
                KitCatalog.Kit kit = catalog.find(id).orElse(null);
                int currentTier = state.tiers().getOrDefault(id, 1);
                if (kit == null || !allowed(player, kit, upgrade, reviewedRevision) || currentTier != reviewedTier) {
                    finish(player, operation, "changed", Map.of()); return;
                }
                KitCatalog.Tier next = upgrade ? kit.tiers().get(currentTier + 1) : kit.tier(currentTier);
                if (next == null) { finish(player, operation, "maximum-tier", Map.of()); return; }
                BigDecimal price = upgrade ? next.upgradeMoney() : kit.price();
                int levels = upgrade ? next.upgradeLevels() : 0;
                try {
                    MoneyAmounts.requireNonNegative(price);
                    MoneyAmounts.normalize(price, configs.file("modules/economy/config.yml").getInt("decimal-places", 2), RoundingMode.UNNECESSARY);
                    if (levels < 0 || levels > 1000 || (levels > 0 && price.signum() > 0)) throw new IllegalArgumentException("Invalid currency");
                } catch (IllegalArgumentException | ArithmeticException invalid) {
                    finish(player, operation, "invalid-price", Map.of()); return;
                }
                if (price.signum() > 0 && !configs.file("modules/economy/config.yml").getBoolean("enabled", true)) {
                    finish(player, operation, "economy-disabled", Map.of()); return;
                }
                if (player.getLevel() < levels) { finish(player, operation, "levels", Map.of("levels", levels)); return; }
                List<KitLedger.Payload> payload = upgrade ? List.of() : payloads(items(player, kit, currentTier));
                final List<KitLedger.CommandReward> commandPayload;
                try { commandPayload = upgrade ? List.of() : rewards.capture(player, id, currentTier); }
                catch (IllegalArgumentException invalid) { finish(player, operation, "no-permission", Map.of()); return; }
                int maxQueue = configs.file(KitCatalog.CONFIG).getInt("overflow.max-stacks", 216);
                String paymentDetail = "kit=" + id + ", tier=" + (upgrade ? currentTier + 1 : currentTier)
                        + ", money=" + price.toPlainString() + ", levels=" + levels + ", provider=" + economy.providerName();
                tell(player, "processing");
                async(player, operation, null, () -> {
                    if (closed.get()) { end(operation); return; }
                    String ref = upgrade ? ledger.prepareUpgrade(operation.player, id, currentTier, currentTier + 1, System.currentTimeMillis())
                            : kit.claimLimit() == 0
                            ? ledger.prepareGrant(operation.player, id, System.currentTimeMillis(), Math.multiplyExact(kit.cooldownSeconds(), 1000), payload, maxQueue, commandPayload)
                            : ledger.prepareGrant(operation.player, id, System.currentTimeMillis(), Math.multiplyExact(kit.cooldownSeconds(), 1000), payload, maxQueue, commandPayload, kit.claimLimit());
                    try { ledger.annotate(ref, paymentDetail); }
                    catch (Exception failure) { markReview(ref, failure); finish(player, operation, "review", Map.of("reference", ref)); return; }
                    owner(player, () -> {
                        if (!allowed(player, kit, upgrade, reviewedRevision) || player.getLevel() < levels
                                || (!upgrade && (!payload.equals(payloads(items(player, kit, currentTier)))
                                || !commandPayload.equals(rewards.capture(player, id, currentTier))))) {
                            cancel(player, operation, ref, upgrade); return;
                        }
                        if (levels > 0) {
                            nativeChange(player, operation, ref, XP_RECEIPT, () -> player.giveExpLevels(-levels),
                                    () -> cancel(player, operation, ref, true),
                                    cleanup -> commit(player, operation, ref, true, cleanup));
                            return;
                        }
                        if (price.signum() == 0) { commit(player, operation, ref, upgrade); return; }
                        Runnable payment = () -> {
                            // Permission checks stay on the owner immediately before dispatch. A
                            // confirmed SQL payment still commits after logout to its private vault.
                            if (closed.get() || configs.revision() != reviewedRevision) { cancel(player, operation, ref, upgrade); return; }
                            try {
                                EconomyService.Transaction result = economy.withdraw(player, price);
                                if (result == null || (result.successful() && (result.amount() == null || result.amount().compareTo(price) != 0)))
                                    uncertain(player, operation, ref, new IllegalStateException("Provider returned an unexpected charged amount"));
                                else if (result.successful()) commit(player, operation, ref, upgrade);
                                else cancel(player, operation, ref, upgrade);
                            } catch (RuntimeException failure) { uncertain(player, operation, ref, failure); }
                        };
                        if (economy.requiresAsyncStorage()) {
                            try { scheduler.runAsync(payment, () -> cancel(player, operation, ref, upgrade)); }
                            catch (RuntimeException failure) { cancel(player, operation, ref, upgrade); }
                        } else payment.run();
                    }, () -> cancel(player, operation, ref, upgrade));
                });
            }, () -> finish(player, operation, "failed", Map.of()));
        });
    }
    private void cancel(Player player, Operation operation, String reference, boolean upgrade) {
        async(player, operation, reference, () -> {
            if (upgrade) ledger.cancelUpgrade(reference); else ledger.cancelPrepared(reference);
            finish(player, operation, "not-charged", Map.of());
        });
    }
    private void commit(Player player, Operation operation, String reference, boolean upgrade) {
        commit(player, operation, reference, upgrade, () -> { });
    }

    private void commit(Player player, Operation operation, String reference, boolean upgrade, Runnable cleanup) {
        async(player, operation, reference, () -> {
            if (upgrade) ledger.commitUpgrade(reference); else ledger.commitPrepared(reference);
            cleanup.run();
            end(operation);
            owner(player, () -> {
                if (closed.get()) return;
                tell(player, upgrade ? "upgraded" : "queued");
                messages.sound(player, "success", 0.45f, 1.25f);
                if (!upgrade) { rewards.resume(player); claim(player); }
            }, () -> end(operation));
        });
    }
    private void uncertain(Player player, Operation operation, String reference, Exception failure) {
        async(player, operation, reference, () -> { markReview(reference, failure); finish(player, operation, "review", Map.of("reference", reference)); });
    }

    /** Starts on the owning region. The verifier reads only the detached saved file. */
    private void nativeChange(Player player, Operation operation, String reference, String keyPrefix, Runnable apply,
                              Runnable cancelBeforeMutation, Consumer<Runnable> commitAfterVerification) {
        final Path path;
        final UUID receipt;
        try {
            receipt = UUID.fromString(reference);
            path = Objects.requireNonNull(checkpoint.file(player), "player data path");
        } catch (RuntimeException unavailable) {
            cancelBeforeMutation.run();
            return;
        }
        if (closed.get()) {
            cancelBeforeMutation.run();
            return;
        }
        // Every operation gets its own marker. An independent claim must not erase review evidence.
        String key = keyPrefix + "_" + receipt;
        try {
            apply.run();
            checkpoint.markAndSave(player, key, receipt);
            checkpoint.verify(path, key, receipt).whenComplete((verified, failure) -> {
                if (closed.get()) {
                    interrupted(operation, reference);
                } else if (failure == null && Boolean.TRUE.equals(verified)) {
                    commitAfterVerification.accept(() -> clearCompletedReceipt(player, key, receipt));
                } else {
                    unconfirmedCheckpoint(player, operation, reference, key);
                }
            });
        } catch (RuntimeException failure) {
            unconfirmedCheckpoint(player, operation, reference, key);
        }
    }

    /** Retry cleanup when a completed native delivery outlived the old player connection. */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        if (closed.get()) return;
        Player player = event.getPlayer();
        var candidates = nativeReceiptSample(player);
        if (candidates.isEmpty()) return;
        Operation operation = tryBegin(player.getUniqueId());
        if (operation == null) return;
        try {
            scheduler.runAsync(() -> {
                try {
                    var completed = ledger.terminalNativeReceipts(operation.player, candidates);
                    if (completed.isEmpty()) { end(operation); return; }
                    owner(player, () -> {
                        try {
                            if (closed.get()) return;
                            var data = player.getPersistentDataContainer();
                            for (var receipt : completed) {
                                String prefix = receipt.kind() == KitLedger.Kind.DELIVERY ? DELIVERY_RECEIPT : XP_RECEIPT;
                                var key = new NamespacedKey(CHECKPOINT_NAMESPACE, prefix + "_" + receipt.id());
                                if (data.has(key, PersistentDataType.STRING)
                                        && receipt.id().toString().equals(data.get(key, PersistentDataType.STRING))) data.remove(key);
                            }
                        } finally {
                            end(operation);
                        }
                    }, () -> end(operation));
                } catch (Exception failure) {
                    end(operation);
                    logger.warning("Could not inspect completed kit receipts: " + failure.getClass().getSimpleName());
                }
            }, () -> end(operation));
        } catch (RuntimeException rejected) {
            end(operation);
        }
    }

    private static List<KitLedger.NativeReceipt> nativeReceiptSample(Player player) {
        var sample = new ArrayList<KitLedger.NativeReceipt>();
        int seen = 0;
        int limit = KitLedger.MAX_NATIVE_RECEIPTS_PER_CHECK;
        for (var key : player.getPersistentDataContainer().getKeys()) {
            if (!CHECKPOINT_NAMESPACE.equals(key.getNamespace())) continue;
            String name = key.getKey();
            KitLedger.Kind kind;
            String suffix;
            if (name.startsWith(DELIVERY_RECEIPT + "_")) {
                kind = KitLedger.Kind.DELIVERY;
                suffix = name.substring(DELIVERY_RECEIPT.length() + 1);
            } else if (name.startsWith(XP_RECEIPT + "_")) {
                kind = KitLedger.Kind.UPGRADE;
                suffix = name.substring(XP_RECEIPT.length() + 1);
            } else continue;
            if (suffix.length() != 36) continue;
            final UUID id;
            try { id = UUID.fromString(suffix); }
            catch (IllegalArgumentException invalid) { continue; }
            if (!id.toString().equals(suffix)) continue;
            var receipt = new KitLedger.NativeReceipt(id, kind);
            seen++;
            // Include later entries on future joins even when many older reviews must be preserved.
            if (sample.size() < limit) sample.add(receipt);
            else {
                int destination = ThreadLocalRandom.current().nextInt(seen);
                if (destination < limit) sample.set(destination, receipt);
            }
        }
        return List.copyOf(sample);
    }

    private void clearCompletedReceipt(Player player, String key, UUID receipt) {
        try {
            checkpoint.clearLater(player, key, receipt);
        } catch (RuntimeException unavailable) {
            // The durable commit already succeeded. A stale marker must never turn it into a review.
            logger.warning("Kit native receipt cleanup could not be scheduled for " + receipt);
        }
    }

    private void unconfirmedCheckpoint(Player player, Operation operation, String reference, String key) {
        async(player, operation, reference, () -> {
            markReview(reference, "Saved player-data receipt " + key + " was not confirmed");
            finish(player, operation, "review", Map.of("reference", reference));
        });
    }

    private boolean claimAllowed(Player player) {
        return !closed.get() && player.isOnline() && catalog.commandEnabled("kit")
                && player.hasPermission("essentialsdx.command.kit") && player.hasPermission("essentialsdx.kits.claim");
    }
    public void claim(Player player) {
        if (!claimAllowed(player)) { tell(player, "no-permission"); return; }
        Operation operation = begin(player);
        if (operation == null) return;
        async(player, operation, null, () -> {
            if (closed.get()) { end(operation); return; }
            var reserved = ledger.reserveDelivery(operation.player, 41);
            if (reserved.isEmpty()) { finish(player, operation, "empty-vault", Map.of()); return; }
            var delivery = reserved.get();
            owner(player, () -> {
                if (!claimAllowed(player)) { release(player, operation, delivery); return; }
                final KitItems.Plan plan;
                final List<KitLedger.Payload> leftovers;
                try {
                    plan = KitItems.plan(KitItems.snapshot(player.getInventory()), decode(delivery.items()), configs.file(KitCatalog.CONFIG).getBoolean("overflow.auto-equip", true));
                    if (plan.delivered() == 0) { release(player, operation, delivery); return; }
                    leftovers = payloads(plan.leftovers()); // No native mutation yet.
                } catch (RuntimeException invalid) { uncertain(player, operation, delivery.id(), invalid); return; }
                nativeChange(player, operation, delivery.id(), DELIVERY_RECEIPT, () -> KitItems.apply(player.getInventory(), plan),
                        () -> release(player, operation, delivery, "failed"),
                        cleanup -> async(player, operation, delivery.id(), () -> {
                            ledger.finishDelivery(delivery.id(), leftovers);
                            cleanup.run();
                            finish(player, operation, "delivered", Map.of("items", plan.delivered(), "remaining", leftovers.size()));
                        }));
            }, () -> release(player, operation, delivery));
        });
    }
    private void release(Player player, Operation operation, KitLedger.Delivery delivery) {
        release(player, operation, delivery, "space");
    }

    private void release(Player player, Operation operation, KitLedger.Delivery delivery, String key) {
        async(player, operation, delivery.id(), () -> {
            ledger.cancelDelivery(delivery.id());
            finish(player, operation, key, Map.of());
        });
    }

    /** Read-only recovery inspection; never automatically grants, refunds, or discards uncertain data. */
    public void review(Player staff, UUID target) {
        if (!reviewAllowed(staff)) { tell(staff, "no-permission"); return; }
        Objects.requireNonNull(target, "target");
        Operation operation = begin(staff);
        if (operation == null) return;
        async(staff, operation, null, () -> {
            var records = ledger.reviews(target, 100);
            var commandRecords = ledger.commandRewards(target, "REVIEW");
            owner(staff, () -> {
                end(operation);
                if (!reviewAllowed(staff)) return;
                for (var command : commandRecords) messages.sendRaw(staff,
                        "<#67E8F9>Command review</#67E8F9> <gray><reference> • kit <kit> • <mode>. Inspect effects before discarding.</gray>",
                        Map.of("reference", command.id(), "kit", command.kit(), "mode", command.mode()));
                tell(staff, records.isEmpty() ? "review-empty" : "review-header", Map.of("player", target, "count", records.size()));
                for (var record : records) tell(staff, "review-entry", Map.of("reference", record.id(), "kind", record.kind(),
                        "kit", record.kit().isBlank() ? "overflow" : record.kit(), "date", Instant.ofEpochMilli(record.createdMillis()),
                        "items", record.itemCount(), "reason", record.reason()));
            }, () -> end(operation));
        });
    }
    private boolean reviewAllowed(Player staff) {
        return !closed.get() && staff.isOnline() && catalog.commandEnabled("kit")
                && staff.hasPermission("essentialsdx.command.kit") && staff.hasPermission("essentialsdx.kits.review");
    }
}
