package com.dravorax.essentialsdx.vanishproxy;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketListenerAbstract;
import com.github.retrooper.packetevents.event.PacketListenerPriority;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerPlayerInfoUpdate;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSpawnEntity;
import com.google.inject.Inject;
import com.velocitypowered.api.event.PostOrder;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.player.ServerPreConnectEvent;
import com.velocitypowered.api.event.proxy.ProxyInitializeEvent;
import com.velocitypowered.api.event.proxy.ProxyShutdownEvent;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.scheduler.ScheduledTask;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.util.HashSet;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.LongAdder;
import java.util.stream.Collectors;
import net.kyori.adventure.text.Component;
import org.postgresql.Driver;
import org.slf4j.Logger;

/** The final visibility boundary for backend and proxy-generated player packets. */
public final class VanishProxy {
    private static final String PERMISSION = "essentialsdx.vanish.see";
    private static final int MAX_HIDDEN = 1024;
    private static final long FRESH = TimeUnit.SECONDS.toNanos(8);
    private record Visibility(Set<UUID> hidden, Set<UUID> observers, long appliedAt) { }

    private final ProxyServer proxy;
    private final Logger logger;
    private final UUID instance = UUID.randomUUID();
    private final Properties connectionOptions = new Properties();
    private final LongAdder withheldTabs = new LongAdder();
    private final LongAdder withheldSpawns = new LongAdder();
    private volatile Visibility visibility = new Visibility(Set.of(), Set.of(), 0L);
    private volatile long acknowledgedAt;
    private String id;
    private String jdbc;
    private Connection connection;
    private ScheduledTask polling;
    private PacketListenerAbstract filter;
    private boolean stopped;
    private long lastWarning;

    @Inject public VanishProxy(ProxyServer proxy, Logger logger) {
        this.proxy = proxy;
        this.logger = logger;
    }

    @Subscribe public void start(ProxyInitializeEvent ignored) {
        id = System.getenv("EDX_VANISH_PROXY_ID");
        jdbc = System.getenv("EDX_VANISH_JDBC_URL");
        String user = System.getenv("EDX_VANISH_DB_USER");
        String password = System.getenv("EDX_VANISH_DB_PASSWORD");
        if (id == null || !id.matches("[a-z][a-z0-9._-]{0,63}") || !safeUrl(jdbc)
                || user == null || user.isBlank() || password == null || password.isEmpty()) {
            logger.error("EssentialsDX network vanish requires a unique proxy ID and a protected PostgreSQL connection.");
            return;
        }
        connectionOptions.setProperty("user", user);
        connectionOptions.setProperty("password", password);
        connectionOptions.setProperty("connectTimeout", "2");
        connectionOptions.setProperty("socketTimeout", "2");
        try {
            filter = new OutboundPrivacy();
            PacketEvents.getAPI().getEventManager().registerListener(filter);
            polling = proxy.getScheduler().buildTask(this, this::refresh).repeat(Duration.ofSeconds(1)).schedule();
        } catch (RuntimeException | LinkageError unavailable) {
            logger.error("EssentialsDX network vanish could not register its packet filter.");
        }
    }

    private static boolean safeUrl(String jdbc) {
        return jdbc != null && (jdbc.matches("jdbc:postgresql://[A-Za-z0-9.-]+:[0-9]{1,5}/[A-Za-z0-9_]+\\?sslmode=verify-full")
                || jdbc.matches("jdbc:postgresql://127\\.0\\.0\\.1:[0-9]{1,5}/[A-Za-z0-9_]+\\?sslmode=disable"));
    }

    @Subscribe(order = PostOrder.LAST)
    public void gate(ServerPreConnectEvent event) {
        if (fresh()) return;
        event.setResult(ServerPreConnectEvent.ServerResult.denied());
        event.getPlayer().sendMessage(Component.text("Network visibility is still syncing. Please try again shortly."));
    }

    private boolean fresh() {
        long applied = acknowledgedAt;
        return applied != 0 && System.nanoTime() - applied < FRESH;
    }

    private synchronized void refresh() {
        if (stopped) return;
        try {
            if (connection == null || connection.isClosed()) connection = new Driver().connect(jdbc, connectionOptions);
            acknowledge(readAndApply());
            if (acknowledgedAt == 0) logger.info("EssentialsDX network vanish filter ready on {}.", id);
            acknowledgedAt = System.nanoTime();
        } catch (SQLException | RuntimeException unavailable) {
            acknowledgedAt = 0;
            closeConnection();
            long now = System.nanoTime();
            if (lastWarning == 0 || now - lastWarning >= TimeUnit.MINUTES.toNanos(1)) {
                logger.warn("EssentialsDX network vanish could not refresh visibility. Check PostgreSQL and the proxy ID.");
                lastWarning = now;
            }
        }
    }

    private void acknowledge(long revision) throws SQLException {
        try (var query = connection.prepareStatement("""
                INSERT INTO edx_region_vanish_proxy(proxy_id,instance_id,revision,acknowledged_at)
                VALUES (?,?,?,clock_timestamp())
                ON CONFLICT(proxy_id) DO UPDATE SET instance_id=EXCLUDED.instance_id, revision=EXCLUDED.revision,
                    acknowledged_at=EXCLUDED.acknowledged_at
                WHERE edx_region_vanish_proxy.instance_id=EXCLUDED.instance_id
                    OR edx_region_vanish_proxy.acknowledged_at < clock_timestamp()-INTERVAL '10 seconds'
                """)) {
            query.setQueryTimeout(2);
            query.setString(1, id);
            query.setObject(2, instance);
            query.setLong(3, revision);
            if (query.executeUpdate() != 1) throw new SQLException("Proxy identity is already running");
        }
    }

    private long readAndApply() throws SQLException {
        Set<UUID> hidden = new HashSet<>();
        long revision;
        try (var query = connection.prepareStatement("""
                SELECT v.revision, h.player_id
                FROM edx_region_vanish_version v LEFT JOIN edx_region_vanish h ON TRUE
                WHERE v.singleton=TRUE LIMIT 1025
                """)) {
            query.setQueryTimeout(2);
            try (var rows = query.executeQuery()) {
                if (!rows.next()) throw new SQLException("Missing visibility version");
                revision = rows.getLong(1);
                do {
                    var player = rows.getObject(2, UUID.class);
                    if (player != null) hidden.add(player);
                } while (rows.next());
            }
        }
        if (hidden.size() > MAX_HIDDEN) throw new SQLException("Visibility capacity exceeded");
        var viewers = proxy.getAllPlayers();
        Set<UUID> observers = viewers.stream().filter(player -> player.hasPermission(PERMISSION))
                .map(Player::getUniqueId).collect(Collectors.toUnmodifiableSet());
        visibility = new Visibility(Set.copyOf(hidden), observers, System.nanoTime());
        if (!hidden.isEmpty()) {
            for (Player viewer : viewers) {
                UUID viewerId = viewer.getUniqueId();
                if (observers.contains(viewerId)) continue;
                var tab = viewer.getTabList();
                for (UUID target : hidden) {
                    if (!target.equals(viewerId) && tab.containsEntry(target)) tab.removeEntry(target);
                }
            }
        }
        return revision;
    }

    private final class OutboundPrivacy extends PacketListenerAbstract {
        OutboundPrivacy() { super(PacketListenerPriority.HIGHEST); }

        @Override public void onPacketSend(PacketSendEvent event) {
            if (event.isCancelled()) return;
            var type = event.getPacketType();
            if (type != PacketType.Play.Server.PLAYER_INFO_UPDATE && type != PacketType.Play.Server.SPAWN_ENTITY) return;
            var policy = visibility;
            UUID viewer = event.getUser().getUUID();
            if (viewer != null && policy.observers().contains(viewer)) return;
            boolean ready = policy.appliedAt() != 0 && System.nanoTime() - policy.appliedAt() < FRESH;
            if (ready && policy.hidden().isEmpty()) return;
            try {
                if (type == PacketType.Play.Server.PLAYER_INFO_UPDATE) {
                    var packet = new WrapperPlayServerPlayerInfoUpdate(event);
                    int sent = packet.getEntries().size();
                    var entries = packet.getEntries().stream()
                            .filter(entry -> entry.getProfileId().equals(viewer)
                                    || ready && !policy.hidden().contains(entry.getProfileId())).toList();
                    if (entries.size() < sent) withheldTabs.add(sent - entries.size());
                    if (entries.isEmpty()) event.setCancelled(true);
                    else if (entries.size() != sent) {
                        packet.setEntries(entries);
                        event.markForReEncode(true);
                    }
                } else {
                    var packet = new WrapperPlayServerSpawnEntity(event);
                    if (packet.getEntityType() == EntityTypes.PLAYER
                            && packet.getUUID().filter(id -> id.equals(viewer) || ready && !policy.hidden().contains(id)).isEmpty()) {
                        event.setCancelled(true);
                        withheldSpawns.increment();
                    }
                }
            } catch (RuntimeException invalid) {
                event.setCancelled(true);
            }
        }
    }

    @Subscribe public synchronized void stop(ProxyShutdownEvent ignored) {
        stopped = true;
        if (polling != null) polling.cancel();
        if (filter != null) PacketEvents.getAPI().getEventManager().unregisterListener(filter);
        closeConnection();
        logger.info("Network vanish withheld {} tab records and {} player spawns.", withheldTabs.sum(), withheldSpawns.sum());
    }

    private void closeConnection() {
        if (connection == null) return;
        try { connection.close(); } catch (SQLException ignored) { }
        connection = null;
    }
}
