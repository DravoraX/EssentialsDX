package com.dravorax.essentialsdx.economy;

import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.logging.Level;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

public final class EconomyRepository implements AutoCloseable {
    private final JavaPlugin plugin;
    private final PlatformScheduler scheduler;
    private final Path file;
    private final ConcurrentHashMap<UUID, Account> accounts = new ConcurrentHashMap<>();
    private final ReentrantReadWriteLock lock = new ReentrantReadWriteLock();
    private final AtomicBoolean dirty = new AtomicBoolean();
    private final AtomicBoolean writeScheduled = new AtomicBoolean();
    private final AtomicBoolean closed = new AtomicBoolean();
    private boolean loadedSuccessfully;
    private final com.dravorax.essentialsdx.diagnostics.OperationMetrics metrics =
            com.dravorax.essentialsdx.diagnostics.OperationMetrics.named("economy-save");

    public EconomyRepository(final JavaPlugin plugin, final PlatformScheduler scheduler, final String configuredFile) {
        this.plugin = plugin;
        this.scheduler = scheduler;
        final Path root = plugin.getDataFolder().toPath().toAbsolutePath().normalize();
        this.file = root.resolve(configuredFile).normalize();
        if (!file.startsWith(root)) {
            throw new IllegalArgumentException("Economy storage path must remain inside the plugin data folder");
        }
    }

    public void load() {
        loadedSuccessfully = false;
        final YamlConfiguration yaml = com.dravorax.essentialsdx.storage.AtomicYamlStore.load(file);
        final ConfigurationSection section = yaml.getConfigurationSection("accounts");
        if (section == null) {
            if (yaml.contains("accounts")) throw new IllegalStateException("Invalid data section in " + file);
            loadedSuccessfully = true;
            return;
        }
        for (final String rawId : section.getKeys(false)) {
            try {
                final UUID id = UUID.fromString(rawId);
                if (!section.isConfigurationSection(rawId) || !section.isSet(rawId + ".balance"))
                    throw new IllegalArgumentException("Account balance is missing");
                final String rawAmount = section.getString(rawId + ".balance", "invalid");
                final BigDecimal balance = new BigDecimal(rawAmount);
                MoneyAmounts.requireNonNegative(balance);
                accounts.put(id, new Account(section.getString(rawId + ".name", rawId), balance));
            } catch (final IllegalArgumentException exception) {
                throw new IllegalStateException("Malformed record " + rawId + " in " + file + "; original data preserved", exception);
            }
        }
        loadedSuccessfully = true;
    }

    public BigDecimal balance(final UUID playerId, final String playerName, final BigDecimal startingBalance) {
        MoneyAmounts.requireNonNegative(startingBalance);
        lock.writeLock().lock();
        try {
            if (closed.get()) throw new IllegalStateException("Economy storage is closed");
            final Account existing = accounts.get(playerId);
            if (existing != null) {
                if (!existing.name.equals(playerName)) {
                    accounts.put(playerId, new Account(playerName, existing.balance));
                    markDirty();
                }
                return existing.balance;
            }
            accounts.put(playerId, new Account(playerName, startingBalance));
            markDirty();
            return startingBalance;
        } finally {
            lock.writeLock().unlock();
        }
    }

    public EconomyService.Transaction deposit(final UUID playerId, final String playerName, final BigDecimal amount,
                                               final BigDecimal startingBalance, final BigDecimal maximum) {
        MoneyAmounts.requireNonNegative(amount);
        MoneyAmounts.requireNonNegative(startingBalance);
        MoneyAmounts.requireNonNegative(maximum);
        lock.writeLock().lock();
        try {
            if (closed.get()) throw new IllegalStateException("Economy storage is closed");
            final BigDecimal current = account(playerId, playerName, startingBalance).balance;
            final BigDecimal next = current.add(amount);
            if (next.compareTo(maximum) > 0) {
                return EconomyService.Transaction.failure(amount, current, "maximum balance exceeded");
            }
            accounts.put(playerId, new Account(playerName, next));
            markDirty();
            return EconomyService.Transaction.success(amount, next);
        } finally {
            lock.writeLock().unlock();
        }
    }

    public EconomyService.Transaction withdraw(final UUID playerId, final String playerName, final BigDecimal amount,
                                                final BigDecimal startingBalance) {
        MoneyAmounts.requireNonNegative(amount);
        MoneyAmounts.requireNonNegative(startingBalance);
        lock.writeLock().lock();
        try {
            if (closed.get()) throw new IllegalStateException("Economy storage is closed");
            final BigDecimal current = account(playerId, playerName, startingBalance).balance;
            if (current.compareTo(amount) < 0) {
                return EconomyService.Transaction.failure(amount, current, "insufficient funds");
            }
            final BigDecimal next = current.subtract(amount);
            accounts.put(playerId, new Account(playerName, next));
            markDirty();
            return EconomyService.Transaction.success(amount, next);
        } finally {
            lock.writeLock().unlock();
        }
    }

    public EconomyService.Transaction transfer(final UUID fromId, final String fromName,
                                                final UUID toId, final String toName, final BigDecimal amount,
                                                final BigDecimal startingBalance, final BigDecimal maximum) {
        MoneyAmounts.requireNonNegative(amount);
        MoneyAmounts.requireNonNegative(startingBalance);
        MoneyAmounts.requireNonNegative(maximum);
        lock.writeLock().lock();
        try {
            if (closed.get()) throw new IllegalStateException("Economy storage is closed");
            final BigDecimal fromBalance = account(fromId, fromName, startingBalance).balance;
            if (fromId.equals(toId))
                return EconomyService.Transaction.failure(amount, fromBalance, "cannot pay yourself");
            final BigDecimal toBalance = account(toId, toName, startingBalance).balance;
            if (fromBalance.compareTo(amount) < 0) {
                return EconomyService.Transaction.failure(amount, fromBalance, "insufficient funds");
            }
            if (toBalance.add(amount).compareTo(maximum) > 0) {
                return EconomyService.Transaction.failure(amount, fromBalance, "recipient maximum balance exceeded");
            }
            accounts.put(fromId, new Account(fromName, fromBalance.subtract(amount)));
            accounts.put(toId, new Account(toName, toBalance.add(amount)));
            markDirty();
            return EconomyService.Transaction.success(amount, fromBalance.subtract(amount));
        } finally {
            lock.writeLock().unlock();
        }
    }

    public List<EconomyService.BalanceEntry> top(final int limit) {
        lock.readLock().lock();
        try {
            final int capacity = Math.max(1, Math.min(100, limit));
            final Comparator<Map.Entry<UUID, Account>> order = Comparator
                    .<Map.Entry<UUID, Account>, BigDecimal>comparing(entry -> entry.getValue().balance).reversed()
                    .thenComparing(entry -> entry.getValue().name, String.CASE_INSENSITIVE_ORDER)
                    .thenComparing(entry -> entry.getKey().toString());
            // O(n log k), O(k) temporary memory, k <= 100. Do not sort/copy every account.
            final var best = new java.util.PriorityQueue<Map.Entry<UUID, Account>>(capacity, order.reversed());
            for (var entry : accounts.entrySet()) {
                if (best.size() < capacity) best.add(entry);
                else if (order.compare(entry, best.peek()) < 0) { best.poll(); best.add(entry); }
            }
            return best.stream().sorted(order).map(entry -> new EconomyService.BalanceEntry(
                    entry.getKey(), entry.getValue().name, entry.getValue().balance)).toList();
        } finally {
            lock.readLock().unlock();
        }
    }

    /** Set is one mutation under the same lock as payments; never a balance-then-deposit race. */
    public EconomyService.Transaction set(final UUID playerId, final String playerName, final BigDecimal amount,
                                           final BigDecimal startingBalance, final BigDecimal maximum) {
        MoneyAmounts.requireNonNegative(amount);
        MoneyAmounts.requireNonNegative(startingBalance);
        MoneyAmounts.requireNonNegative(maximum);
        lock.writeLock().lock();
        try {
            if (closed.get()) throw new IllegalStateException("Economy storage is closed");
            final BigDecimal current = account(playerId, playerName, startingBalance).balance;
            if (amount.signum() < 0 || amount.compareTo(maximum) > 0)
                return EconomyService.Transaction.failure(amount, current, "balance outside configured limits");
            accounts.put(playerId, new Account(playerName, amount));
            markDirty();
            return EconomyService.Transaction.success(amount, amount);
        } finally { lock.writeLock().unlock(); }
    }

    private Account account(final UUID id, final String name, final BigDecimal startingBalance) {
        return accounts.computeIfAbsent(id, ignored -> new Account(name, startingBalance));
    }

    private void markDirty() {
        if (closed.get()) {
            return;
        }
        dirty.set(true);
        scheduleWrite();
    }

    private void scheduleWrite() {
        if (writeScheduled.compareAndSet(false, true)) {
            metrics.queue();
            scheduler.runAsync(this::persistOnce, () -> {
                metrics.dequeue();
                writeScheduled.set(false);
            });
        }
    }

    private synchronized void persistOnce() {
        if (closed.get()) { metrics.dequeue(); writeScheduled.set(false); return; }
        boolean successful = false;
        try {
            if (!dirty.getAndSet(false)) {
                successful = true;
                return;
            }
            write(snapshot());
            successful = true;
        } catch (final IOException exception) {
            dirty.set(true);
            plugin.getLogger().log(Level.SEVERE,
                    "Could not persist economy data; it remains dirty for the next mutation or shutdown", exception);
        } finally {
            metrics.dequeue();
            writeScheduled.set(false);
            if (successful && dirty.get() && !closed.get()) {
                scheduleWrite();
            }
        }
    }

    private List<Map.Entry<UUID, Account>> snapshot() {
        lock.readLock().lock();
        try {
            return new ArrayList<>(accounts.entrySet());
        } finally {
            lock.readLock().unlock();
        }
    }

    private synchronized void write(final List<Map.Entry<UUID, Account>> snapshot) throws IOException {
        final YamlConfiguration yaml = new YamlConfiguration();
        snapshot.stream().sorted(Map.Entry.comparingByKey()).forEach(entry -> {
            final String root = "accounts." + entry.getKey();
            yaml.set(root + ".name", entry.getValue().name);
            yaml.set(root + ".balance", entry.getValue().balance.toPlainString());
        });
        com.dravorax.essentialsdx.storage.AtomicYamlStore.write(file, yaml.saveToString(), "economy-save");
    }

    @Override
    public synchronized void close() {
        if (!loadedSuccessfully || closed.get()) return;
        lock.writeLock().lock();
        try { closed.set(true); }
        finally { lock.writeLock().unlock(); }
        try {
            dirty.set(false);
            write(snapshot());
        } catch (final IOException exception) {
            plugin.getLogger().log(Level.SEVERE, "Could not flush economy data during shutdown", exception);
        }
    }

    private record Account(String name, BigDecimal balance) {
        private Account {
            name = name == null || name.isBlank() ? "Unknown" : name;
            if (balance == null || balance.signum() < 0) {
                throw new IllegalArgumentException("balance must be non-negative");
            }
        }
    }
}
