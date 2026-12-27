package com.dravorax.essentialsdx.regional;

import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.moderation.PunishmentRecord;
import java.sql.SQLException;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Predicate;
import java.util.logging.Logger;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;

/** Bounded async admission after MultiRegionDX classifies the current login attempt. */
final class RegionalMaintenanceLogin implements Listener, AutoCloseable {
    private static final int MAX_CHECKS = 2;
    private static final long WARNING_INTERVAL = TimeUnit.MINUTES.toNanos(1);
    private static final String DEFAULT_MESSAGE = "<orange><bold>Mᴀɪɴᴛᴇɴᴀɴᴄᴇ</bold></orange><newline><gray><reason></gray>";
    private static final String BUSY_MESSAGE = "<orange><bold>Cᴏɴɴᴇᴄᴛɪᴏɴ ᴘᴀᴜsᴇᴅ</bold></orange><newline>"
            + "<gray>Could not verify server access. Please try again shortly.</gray>";

    @FunctionalInterface
    interface AdmissionReader {
        RegionalMaintenanceStore.Admission read(UUID player, String name) throws SQLException;
    }

    @FunctionalInterface
    interface PolicyReader {
        Decision read(UUID player, String name, boolean checkBan, String addressDigest, boolean checkMaintenance) throws SQLException;
    }
    record Decision(PunishmentRecord ban, UUID ipBan, RegionalMaintenanceStore.Admission maintenance,
                    boolean unresolvedSaleElsewhere, boolean unresolvedKitElsewhere) {
        Decision(PunishmentRecord ban, UUID ipBan, RegionalMaintenanceStore.Admission maintenance,
                 boolean unresolvedSaleElsewhere) {
            this(ban, ipBan, maintenance, unresolvedSaleElsewhere, false);
        }
        Decision(PunishmentRecord ban, UUID ipBan, RegionalMaintenanceStore.Admission maintenance) {
            this(ban, ipBan, maintenance, false, false);
        }
    }

    private final ConfigurationManager configs;
    private final MessageService messages;
    private final Predicate<UUID> verifiedTransfer;
    private final PolicyReader reader;
    private final boolean bansInstalled;
    private final boolean inventoryRecoveryInstalled;
    private final RegionalIpBanAccess ipBans;
    private final Logger logger;
    private final Semaphore reads = new Semaphore(MAX_CHECKS);
    private final AtomicLong lastWarning = new AtomicLong();
    private volatile AllowlistSnapshot allowlist;
    private volatile boolean closed;

    RegionalMaintenanceLogin(ConfigurationManager configs, MessageService messages, Predicate<UUID> verifiedTransfer,
                             AdmissionReader reader, Logger logger) {
        this(configs, messages, verifiedTransfer, false, null,
                (player, name, ban, address, maintenance) -> new Decision(null, null, reader.read(player, name)), logger);
    }

    RegionalMaintenanceLogin(ConfigurationManager configs, MessageService messages, Predicate<UUID> verifiedTransfer,
                             boolean bansInstalled, RegionalIpBanAccess ipBans, PolicyReader reader, Logger logger) {
        this(configs, messages, verifiedTransfer, bansInstalled, ipBans, false, reader, logger);
    }

    RegionalMaintenanceLogin(ConfigurationManager configs, MessageService messages, Predicate<UUID> verifiedTransfer,
                             boolean bansInstalled, RegionalIpBanAccess ipBans, boolean inventoryRecoveryInstalled,
                             PolicyReader reader, Logger logger) {
        this.configs = configs;
        this.messages = messages;
        this.bansInstalled = bansInstalled;
        this.inventoryRecoveryInstalled = inventoryRecoveryInstalled;
        this.ipBans = ipBans;
        this.verifiedTransfer = verifiedTransfer;
        this.reader = reader;
        this.logger = logger;
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    @SuppressWarnings("deprecation") // Keep the legacy event setter across supported worker API versions.
    public void onPreLogin(AsyncPlayerPreLoginEvent event) {
        if (closed || event.getLoginResult() != AsyncPlayerPreLoginEvent.Result.ALLOWED) return;
        var file = configs.file(RegionalMaintenanceCommands.FILE);
        boolean checkMaintenance = file.getBoolean("enabled", true);
        boolean checkBan = bansInstalled && RegionalBanSessions.enabled(configs);
        if (!checkMaintenance && !checkBan && ipBans == null && !inventoryRecoveryInstalled) return;
        UUID player = event.getUniqueId();
        String name = event.getName();
        String addressDigest;

        try {
            // The source capture checks bans before routing. An already-routed request must
            // finish its restore, then pass the destination owner check. Rejecting it here can strand it.
            if (verifiedTransfer.test(player)) return;
            checkMaintenance = checkMaintenance && !configured(file).contains(player, name);
            if (!checkMaintenance && !checkBan && ipBans == null && !inventoryRecoveryInstalled) return;
            addressDigest = ipBans == null ? null : ipBans.address(event);
            if (ipBans != null && addressDigest == null) throw new RegionalIpBanAccess.Unavailable();
        } catch (RuntimeException | LinkageError failure) {
            unavailable(event, failure);
            return;
        }

        // A burst must not queue arbitrary login work, occupy the write pool, or block an entity tick.
        if (!reads.tryAcquire()) {
            unavailable(event, null);
            return;
        }
        try {
            var decision = reader.read(player, name, checkBan, addressDigest, checkMaintenance);
            if (closed) return;
            if (decision.ban() != null) {
                event.disallow(AsyncPlayerPreLoginEvent.Result.KICK_BANNED,
                        RegionalBanSessions.denialMessage(configs, messages, decision.ban()));
                return;
            }
            if (decision.ipBan() != null) {
                event.disallow(AsyncPlayerPreLoginEvent.Result.KICK_BANNED,
                        RegionalIpBanAccess.denialMessage(configs, messages, decision.ipBan()));
                return;
            }
            if (inventoryRecoveryInstalled && decision.unresolvedSaleElsewhere()) {
                event.disallow(AsyncPlayerPreLoginEvent.Result.KICK_OTHER, messages.legacy(
                        "<orange>An unresolved sale must be reviewed on its original worker.</orange>", Map.of()));
                return;
            }
            if (inventoryRecoveryInstalled && decision.unresolvedKitElsewhere()) {
                event.disallow(AsyncPlayerPreLoginEvent.Result.KICK_OTHER, messages.legacy(
                        "<orange>An unresolved kit delivery must be reviewed on its original worker.</orange>", Map.of()));
                return;
            }
            var admission = decision.maintenance();
            if (admission != null && admission.state().active() && !admission.allowlisted())
                event.disallow(AsyncPlayerPreLoginEvent.Result.KICK_OTHER,
                        messages.legacy(file.getString("login-message", DEFAULT_MESSAGE), Map.of("reason", admission.state().reason())));
        } catch (SQLException | RuntimeException failure) {
            unavailable(event, failure);
        } finally {
            reads.release();
        }
    }

    private RegionalMaintenanceCommands.ConfiguredAllows configured(YamlConfiguration file) {
        var current = allowlist;
        if (current != null && current.source() == file) return current.entries();
        var entries = RegionalMaintenanceCommands.configuredAllows(file);
        allowlist = new AllowlistSnapshot(file, entries);
        return entries;
    }

    @SuppressWarnings("deprecation")
    private void unavailable(AsyncPlayerPreLoginEvent event, Throwable failure) {
        if (closed) return;
        if (failure != null) {
            long previous = lastWarning.get();
            long now = System.nanoTime();
            if ((previous == 0 || now - previous >= WARNING_INTERVAL) && lastWarning.compareAndSet(previous, now)) {
                logger.warning("Regional login policies could not verify fresh login access (" + failure.getClass().getSimpleName() + ").");
            }
        }
        event.disallow(AsyncPlayerPreLoginEvent.Result.KICK_OTHER, messages.legacy(BUSY_MESSAGE, Map.of()));
    }

    @Override public void close() { closed = true; allowlist = null; }

    private record AllowlistSnapshot(YamlConfiguration source, RegionalMaintenanceCommands.ConfiguredAllows entries) { }
}

