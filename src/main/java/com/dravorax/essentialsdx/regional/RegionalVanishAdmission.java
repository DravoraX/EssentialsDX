package com.dravorax.essentialsdx.regional;

import java.sql.SQLException;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;
import org.bukkit.event.player.PlayerJoinEvent;

/** Reads the durable visibility before either a fresh login or a transfer is admitted. */
final class RegionalVanishAdmission implements Listener, AutoCloseable {
    enum Visibility { VISIBLE, HIDDEN, REFUSED }
    private static final long EXPIRY = TimeUnit.SECONDS.toNanos(60);
    private static final String UNAVAILABLE = "Could not verify network visibility. Please reconnect.";
    private record Admission(AsyncPlayerPreLoginEvent event, boolean hidden, long expires) { }

    private final DataSource source;
    private final Map<UUID, Admission> admissions = new HashMap<>();
    private final Semaphore reads = new Semaphore(4);
    private volatile boolean closed;

    RegionalVanishAdmission(DataSource source) { this.source = source; }

    @EventHandler(priority = EventPriority.HIGH)
    @SuppressWarnings("deprecation")
    public void lookup(AsyncPlayerPreLoginEvent event) {
        if (closed || event.getLoginResult() != AsyncPlayerPreLoginEvent.Result.ALLOWED) return;
        if (!reads.tryAcquire()) {
            reject(event);
            return;
        }
        try (var connection = source.getConnection()) {
            boolean hidden = RegionalVanishStore.revision(connection, event.getUniqueId()) > 0;
            long now = System.nanoTime();
            synchronized (admissions) {
                admissions.values().removeIf(value -> now - value.expires() >= 0);
                if (!closed && admissions.size() < 512) {
                    admissions.put(event.getUniqueId(), new Admission(event, hidden, now + EXPIRY));
                } else reject(event);
            }
        } catch (RuntimeException | SQLException failure) {
            reject(event);
        } finally {
            reads.release();
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void rejected(AsyncPlayerPreLoginEvent event) {
        if (event.getLoginResult() == AsyncPlayerPreLoginEvent.Result.ALLOWED) return;
        synchronized (admissions) {
            Admission entry = admissions.get(event.getUniqueId());
            if (entry != null && entry.event() == event) admissions.remove(event.getUniqueId());
        }
    }

    @SuppressWarnings("deprecation")
    Visibility applyJoin(PlayerJoinEvent event) {
        Admission entry;
        synchronized (admissions) {
            entry = admissions.remove(event.getPlayer().getUniqueId());
        }
        if (entry == null || System.nanoTime() - entry.expires() >= 0) {
            event.setJoinMessage(null);
            event.getPlayer().kickPlayer(UNAVAILABLE);
            return Visibility.REFUSED;
        }
        if (entry.hidden()) event.setJoinMessage(null);
        return entry.hidden() ? Visibility.HIDDEN : Visibility.VISIBLE;
    }

    @SuppressWarnings("deprecation")
    private static void reject(AsyncPlayerPreLoginEvent event) {
        event.disallow(AsyncPlayerPreLoginEvent.Result.KICK_OTHER, UNAVAILABLE);
    }

    @Override public void close() {
        closed = true;
        synchronized (admissions) { admissions.clear(); }
    }
}
