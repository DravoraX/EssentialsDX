package com.dravorax.essentialsdx.economy;

import com.dravorax.essentialsdx.platform.PlatformScheduler;
import com.dravorax.essentialsdx.storage.PlayerDataCheckpoint;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.*;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.configuration.file.YamlConfiguration;

/** Explicit cross-resource sale protocol. Ambiguous inventory checkpoints are retained for staff review. */
public final class SqlSaleCoordinator {
    private final Backend backend;
    private final SellService pricing;
    private final PlatformScheduler scheduler;
    private final PlayerDataCheckpoint checkpoint;
    private final Map<UUID, Operation> busy = new ConcurrentHashMap<>();
    private final java.util.concurrent.Semaphore capacity = new java.util.concurrent.Semaphore(64);
    public interface Backend {
        /** Runs on the player owner. Null indicates no eligible local session. */
        SaleSession open(Player player);
        void execute(UUID player, Runnable action, Runnable unavailable);
    }

    /** Captures detached storage authority. Only current() is read on the owner thread. */
    public interface SaleSession {
        boolean current();
        boolean prepare(SqlEconomyLedger.SaleRecord sale);
        void cancelUnstarted(UUID sale);
        Optional<SqlEconomyLedger.SaleRecord> find(UUID sale);
        EconomyService.Transaction confirm(UUID sale, boolean checkpointRequired);
    }

    private static final class Operation {
        final UUID owner;
        final Player player;
        final SaleSession session;
        Player reconnect;

        Operation(Player player, SaleSession session) {
            this.owner = player.getUniqueId();
            this.player = player;
            this.session = session;
        }
    }

    private Operation begin(Player player) {
        final SaleSession session;
        try {
            session = backend.open(player);
            if (session == null || !session.current()) return null;
        } catch (RuntimeException | LinkageError unavailable) {
            return null;
        }
        if (!capacity.tryAcquire()) return null;
        var operation = new Operation(player, session);
        if (busy.putIfAbsent(operation.owner, operation) != null) { capacity.release(); return null; }
        return operation;
    }
    private void end(Operation operation) {
        final Player reconnect;
        synchronized (operation) {
            if (!busy.remove(operation.owner, operation)) return;
            reconnect = operation.reconnect;
            operation.reconnect = null;
            capacity.release();
        }
        if (reconnect != null) scheduler.runEntity(reconnect, () -> reconcile(reconnect), () -> { });
    }
    private static final java.util.logging.Logger LOGGER = java.util.logging.Logger.getLogger("EssentialsDX");
    public SqlSaleCoordinator(SqlEconomyService economy, SellService pricing, PlatformScheduler scheduler,
                              PlayerDataCheckpoint checkpoint) {
        this(standalone(economy, scheduler), pricing, scheduler, checkpoint);
    }

    public SqlSaleCoordinator(Backend backend, SellService pricing, PlatformScheduler scheduler,
                              PlayerDataCheckpoint checkpoint) {
        this.backend = Objects.requireNonNull(backend);
        this.pricing = pricing;
        this.scheduler = scheduler;
        this.checkpoint = Objects.requireNonNull(checkpoint);
    }
    public boolean busy(UUID player) { return busy.containsKey(player); }

    private static Backend standalone(SqlEconomyService economy, PlatformScheduler scheduler) {
        return new Backend() {
            @Override public SaleSession open(Player player) {
                return new SaleSession() {
                    @Override public boolean current() { return true; }
                    @Override public boolean prepare(SqlEconomyLedger.SaleRecord sale) {
                        if (!economy.ledger().prepareSaleIfIdle(sale)) return false;
                        economy.ledger().saleState(sale.id(), "DEBIT_INTENT");
                        return true;
                    }
                    @Override public void cancelUnstarted(UUID id) { economy.ledger().saleState(id, "CANCELLED"); }
                    @Override public Optional<SqlEconomyLedger.SaleRecord> find(UUID sale) {
                        return economy.ledger().findSale(sale);
                    }
                    @Override public EconomyService.Transaction confirm(UUID id, boolean checkpointRequired) {
                        if (checkpointRequired) economy.ledger().saleState(id, "ITEMS_SAVED");
                        return economy.completeSale(id);
                    }
                };
            }
            @Override public void execute(UUID player, Runnable action, Runnable unavailable) {
                scheduler.runAsync(action, unavailable);
            }
        };
    }

    public void sell(Player player, Supplier<List<ItemStack>> currentItems, String permission,
                     BooleanSupplier enabled, Runnable beforeCheckpoint, Consumer<SellService.Sale> complete) {
        final Operation operation = begin(player);
        if (operation == null) {
            complete.accept(SellService.Sale.failure("Your session is unavailable, a sale is already being processed, or the server sale budget is full.")); return;
        }
        final List<ItemStack> captured;
        final SellService.Quote quote;
        final String items;
        try {
            final SellPricing prices = pricing.pricePolicy();
            captured = selected(currentItems.get(), prices).stream().map(ItemStack::clone).toList();
            quote = pricing.quote(captured, prices);
            final var yaml = new YamlConfiguration();
            yaml.set("items", captured);
            items = yaml.saveToString(); // Bukkit serialization stays on the owning region.
        } catch (RuntimeException failure) {
            end(operation);
            complete.accept(SellService.Sale.failure("Unable to inspect these items. Nothing was sold."));
            return;
        }
        if (!enabled.getAsBoolean()) {
            end(operation);
            complete.accept(SellService.Sale.failure("Selling configuration or the open menu changed. No items sold."));
            return;
        }
        if (quote.total().signum() <= 0) {
            end(operation); complete.accept(SellService.Sale.noItems()); return;
        }
        final UUID id = UUID.randomUUID();
        final var record = new SqlEconomyLedger.SaleRecord(id, operation.owner, player.getName(), items, quote.total(), "PREPARED");
        backend.execute(operation.owner, () -> {
            try {
                if (!operation.session.prepare(record)) {
                    finish(operation, complete, SellService.Sale.failure("An earlier sale requires recovery. No new items sold."));
                    return;
                }
                // A durable debit intent already exists before this owner callback can mutate inventory.
                scheduler.runEntity(player, () -> {
                    final List<ItemStack> actual;
                    final Path nativeFile;
                    try {
                        nativeFile = checkpoint.file(player);
                        final SellPricing prices = pricing.pricePolicy();
                        actual = selected(currentItems.get(), prices);
                        // Recheck the menu revision after price reads so a concurrent
                        // reload cannot cross the last authorization boundary.
                        if (!player.isOnline() || !player.hasPermission(permission) || !actual.equals(captured)
                                || pricing.quote(actual, prices).total().compareTo(quote.total()) != 0 || !enabled.getAsBoolean()
                                || !prices.equals(pricing.pricePolicy())
                                || !operation.session.current()) {
                            cancel(operation, id, complete, "Inventory, permission or module changed. No items sold."); return;
                        }
                    }
                    catch (RuntimeException failure) {
                        cancel(operation, id, complete, "Unable to verify inventory or locate player data. Nothing was sold.");
                        return;
                    }
                    try {
                        actual.forEach(stack -> stack.setAmount(0));
                        beforeCheckpoint.run();
                        checkpoint.markAndSave(player, SaleReceipt.IDENTIFIER, id);
                        checkpoint.verify(nativeFile, SaleReceipt.IDENTIFIER, id).whenComplete((saved, failure) -> {
                            if (failure != null || !Boolean.TRUE.equals(saved)) {
                                review(operation, id, complete, failure);
                                return;
                            }
                            credit(operation, id, quote, complete);
                        });
                    } catch (RuntimeException failure) {
                        review(operation, id, complete, failure);
                    }
                }, () -> cancel(operation, id, complete, "Player disconnected before item removal."));
            } catch (RuntimeException failure) { review(operation, id, complete, failure); }
        }, () -> finish(operation, complete, SellService.Sale.failure("Sale did not start because the plugin is shutting down. Nothing was sold.")));
    }

    private void credit(Operation operation, UUID id, SellService.Quote quote, Consumer<SellService.Sale> complete) {
        backend.execute(operation.owner, () -> {
            try {
                final var result = operation.session.confirm(id, true);
                if (!result.successful()) {
                    finish(operation, complete, SellService.Sale.failure(result.error()
                            + "; items retained in the recovery record. Ask an administrator to review " + id));
                    return;
                }
                finish(operation, complete, new SellService.Sale(true, quote.items(), quote.stacks(),
                        quote.total(), result.balance(), ""));
            } catch (RuntimeException failure) {
                review(operation, id, complete, failure);
            }
        }, () -> review(operation, id, complete,
                new IllegalStateException("Shutdown interrupted the sale after its inventory checkpoint")));
    }

    /** Capture on the owner. Recovery requires the matching saved receipt and never debits inventory. */
    public void reconcile(Player player) {
        final Optional<UUID> receipt = SaleReceipt.read(player);
        if (receipt.isEmpty()) return;
        var previous = busy.get(player.getUniqueId());
        if (previous != null && previous.player != player) {
            synchronized (previous) {
                if (busy.get(previous.owner) == previous) {
                    // Leave the old operation in charge until its last callback returns.
                    previous.reconnect = player;
                    return;
                }
            }
        }
        final Operation operation = begin(player);
        if (operation == null) return;
        final UUID id = receipt.orElseThrow();
        final Path nativeFile;
        try {
            nativeFile = checkpoint.file(player);
        } catch (RuntimeException failure) {
            recoveryFailed(operation, id, failure);
            return;
        }
        backend.execute(operation.owner, () -> {
            try {
                var record = operation.session.find(id).orElse(null);
                if (record == null || !record.playerId().equals(operation.owner)) {
                    end(operation);
                    return;
                }
                boolean requiresCheckpoint = record.state().equals("DEBIT_INTENT");
                if (!requiresCheckpoint && !record.state().equals("ITEMS_SAVED")) {
                    // A normal join with a completed receipt need not reopen the native inventory file.
                    end(operation);
                    return;
                }
                checkpoint.verify(nativeFile, SaleReceipt.IDENTIFIER, id).whenComplete((saved, failure) -> {
                    if (failure != null || !Boolean.TRUE.equals(saved)) {
                        recoveryFailed(operation, id, failure);
                        return;
                    }
                    recoverVerified(operation, id, requiresCheckpoint);
                });
            } catch (RuntimeException failure) {
                recoveryFailed(operation, id, failure);
            }
        }, () -> end(operation));
    }

    private void recoverVerified(Operation operation, UUID id, boolean requiresCheckpoint) {
        backend.execute(operation.owner, () -> {
            try {
                var result = operation.session.confirm(id, requiresCheckpoint);
                if (!result.successful()) LOGGER.warning("Native sale receipt " + id + " retained for staff recovery.");
            } catch (RuntimeException failure) {
                logRecoveryFailure(id, failure);
            } finally {
                end(operation);
            }
        }, () -> end(operation));
    }

    private void recoveryFailed(Operation operation, UUID id, Throwable failure) {
        logRecoveryFailure(id, failure);
        end(operation);
    }

    private static void logRecoveryFailure(UUID id, Throwable failure) {
        String reason = failure == null ? "saved receipt was not verified" : failure.getClass().getSimpleName();
        LOGGER.warning("Native sale receipt recovery " + id + " deferred (" + reason + "). Review the durable record.");
    }

    private List<ItemStack> selected(List<ItemStack> items, SellPricing prices) {
        return items.stream().filter(item -> pricing.price(item, prices).signum() > 0).toList();
    }
    private void cancel(Operation operation, UUID id, Consumer<SellService.Sale> complete, String reason) {
        backend.execute(operation.owner, () -> {
            try { operation.session.cancelUnstarted(id); }
            catch (RuntimeException failure) {
                // The inventory was not debited, but the durable intent could not be cleared.
                LOGGER.warning("Could not mark untouched sale " + id + " cancelled (" + failure.getClass().getSimpleName()
                        + "). Original items were retained; review the durable record.");
            }
            finish(operation, complete, SellService.Sale.failure(reason));
        }, () -> {
            LOGGER.warning("Sale " + id + " was not debited, but shutdown prevented clearing its durable intent."
                    + " Original items were retained; review the durable record before recovery.");
            finish(operation, complete, SellService.Sale.failure(reason));
        });
    }
    private void review(Operation operation, UUID id, Consumer<SellService.Sale> complete, Throwable failure) {
        // Do not guess whether an SQL commit or a native inventory checkpoint succeeded.
        String reason = failure == null ? "saved inventory receipt was not verified" : failure.getClass().getSimpleName();
        LOGGER.severe("Sale " + id + " requires review (" + reason
                + "). Verify its inventory debit and credit before retrying.");
        finish(operation, complete, SellService.Sale.failure("Sale outcome needs review. Reference: " + id + ". Do not retry automatically."));
    }
    private void finish(Operation operation, Consumer<SellService.Sale> complete, SellService.Sale sale) {
        end(operation);
        scheduler.runEntity(operation.player, () -> complete.accept(sale), () -> { });
    }
}
