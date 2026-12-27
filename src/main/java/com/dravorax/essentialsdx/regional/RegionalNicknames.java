package com.dravorax.essentialsdx.regional;

import com.dravora.multiregion.api.player.FencedPlayerWrite;
import com.dravorax.essentialsdx.command.NicknameCommands;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;
import org.bukkit.entity.Player;

/** Shares committed nickname state while native display names stay on their owner's scheduler. */
final class RegionalNicknames implements NicknameCommands.Store, AutoCloseable {
    private final RegionalPreferences ownership;
    private final RegionalLedger ledger;
    private final PlayerWriteQueue writes;
    private final PlatformScheduler scheduler;
    private final boolean enabled;
    private final Map<UUID, Entry> sessions = new ConcurrentHashMap<>();
    private volatile boolean closed;

    RegionalNicknames(RegionalPreferences ownership, RegionalLedger ledger, PlayerWriteQueue writes,
                      PlatformScheduler scheduler, boolean enabled) {
        this.ownership = ownership;
        this.ledger = ledger;
        this.writes = writes;
        this.scheduler = scheduler;
        this.enabled = enabled;
    }

    static void initialize(Connection connection) throws SQLException {
        try (var statement = connection.createStatement()) {
            statement.execute("""
                    CREATE TABLE IF NOT EXISTS edx_region_nickname (
                        player_id UUID PRIMARY KEY, nickname TEXT NOT NULL
                        CHECK (char_length(nickname) BETWEEN 1 AND 4096))
                    """);
        }
    }

    void begin(Player player, NicknameCommands commands) {
        if (!enabled || closed) return;
        UUID id = player.getUniqueId();
        var lease = ownership.authority(id).orElse(null);
        if (closed || lease == null) return;
        var entry = new Entry(lease);
        sessions.put(id, entry);
        if (closed) {
            sessions.remove(id, entry);
            return;
        }
        hydrate(player, id, entry, commands, 5);
    }

    private void hydrate(Player player, UUID id, Entry entry, NicknameCommands commands, int attempts) {
        if (!current(id, entry)) return;
        writes.submit(id, () -> ledger.transaction(connection -> read(connection, id))).whenComplete((name, failure) -> {
            if (!current(id, entry)) return;
            if (failure != null) {
                if (attempts > 1) scheduler.runLaterEntity(player,
                        () -> hydrate(player, id, entry, commands, attempts - 1), () -> { }, 20);
                return;
            }
            scheduler.runEntity(player, () -> {
                if (!current(id, entry)) return;
                entry.nickname = name;
                entry.ready = true;
                commands.applySaved(player);
            }, () -> { });
        });
    }

    @Override public Object session(UUID id) {
        var entry = sessions.get(id);
        return entry != null && entry.ready && current(id, entry) ? entry : null;
    }

    @Override public String nickname(UUID id) {
        var entry = sessions.get(id);
        return entry != null && entry.ready && current(id, entry) ? entry.nickname : null;
    }

    @Override public CompletableFuture<Void> change(UUID id, String name, String nickname,
                                                     Object session, BooleanSupplier valid) {
        if (!(session instanceof Entry entry)) {
            return CompletableFuture.failedFuture(new IllegalStateException("Nickname session is not ready"));
        }
        return writes.submit(id, () -> {
            requireCurrent(id, entry, valid);
            ledger.transaction(connection -> {
                RegionalLedger.fence(connection, id, entry.lease);
                requireCurrent(id, entry, valid);
                write(connection, id, nickname);
                return null;
            });
            if (current(id, entry)) entry.nickname = nickname;
            return null;
        });
    }

    private void requireCurrent(UUID id, Entry entry, BooleanSupplier valid) {
        if (!current(id, entry) || !valid.getAsBoolean()) {
            throw new IllegalStateException("Nickname session changed");
        }
    }

    private boolean current(UUID id, Entry entry) {
        return !closed && sessions.get(id) == entry && ownership.authority(id).filter(entry.lease::equals).isPresent();
    }

    private static String read(Connection connection, UUID id) throws SQLException {
        try (var select = connection.prepareStatement("SELECT nickname FROM edx_region_nickname WHERE player_id=?")) {
            select.setObject(1, id);
            try (var rows = select.executeQuery()) { return rows.next() ? rows.getString(1) : null; }
        }
    }

    private static void write(Connection connection, UUID id, String nickname) throws SQLException {
        String sql = nickname == null ? "DELETE FROM edx_region_nickname WHERE player_id=?"
                : "INSERT INTO edx_region_nickname (player_id,nickname) VALUES (?,?) "
                    + "ON CONFLICT (player_id) DO UPDATE SET nickname=EXCLUDED.nickname";
        try (var statement = connection.prepareStatement(sql)) {
            statement.setObject(1, id);
            if (nickname != null) statement.setString(2, nickname);
            statement.executeUpdate();
        }
    }

    void retire(UUID id) { sessions.remove(id); }

    @Override public void close() {
        closed = true;
        sessions.clear();
    }

    private static final class Entry {
        final FencedPlayerWrite lease;
        volatile boolean ready;
        volatile String nickname;

        Entry(FencedPlayerWrite lease) { this.lease = lease; }
    }
}

