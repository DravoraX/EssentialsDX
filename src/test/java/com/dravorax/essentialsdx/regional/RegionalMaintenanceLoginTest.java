package com.dravorax.essentialsdx.regional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;
import java.util.logging.Logger;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;
import org.junit.jupiter.api.Test;

@SuppressWarnings("deprecation")
class RegionalMaintenanceLoginTest {
    @Test void activePolicyDeniesFreshLoginsAndHonorsSavedOrConfiguredNamesCaseInsensitively() {
        var fixture = new Fixture();
        var reads = new AtomicInteger();
        fixture.file.set("allowed-names", List.of("EmergencyAccount"));
        fixture.file.set("login-message", "<yellow>Planned pause <reason></yellow>");
        try (var gate = fixture.gate(player -> false, (player, name) -> {
            reads.incrementAndGet();
            return new RegionalMaintenanceStore.Admission(new RegionalMaintenanceStore.State(true, "Hardware upgrades", 7),
                    name.equalsIgnoreCase("SavedAccount"));
        })) {
            var denied = fixture.event("Visitor");
            gate.onPreLogin(denied);
            verify(denied).disallow(AsyncPlayerPreLoginEvent.Result.KICK_OTHER, "Hardware upgrades");
            verify(fixture.messages).legacy("<yellow>Planned pause <reason></yellow>", Map.of("reason", "Hardware upgrades"));

            var saved = fixture.event("SAVEDACCOUNT");
            gate.onPreLogin(saved);
            verify(saved, never()).disallow(any(AsyncPlayerPreLoginEvent.Result.class), anyString());

            var emergency = fixture.event("emergencyaccount");
            gate.onPreLogin(emergency);
            verify(emergency, never()).disallow(any(AsyncPlayerPreLoginEvent.Result.class), anyString());
            assertEquals(2, reads.get());
        }
    }

    @Test void confirmedHandoffSkipsStorageAndPreviousDenialsAreNeverOverridden() {
        var fixture = new Fixture();
        var classified = new AtomicInteger();
        try (var gate = fixture.gate(player -> {
            classified.incrementAndGet();
            return true;
        }, (id, name) -> { throw new AssertionError("A verified handoff must not read admission SQL"); })) {
            var prior = fixture.event("Transfer");
            when(prior.getLoginResult()).thenReturn(AsyncPlayerPreLoginEvent.Result.KICK_BANNED);
            gate.onPreLogin(prior);
            verify(prior, never()).disallow(any(AsyncPlayerPreLoginEvent.Result.class), anyString());
            verify(prior, never()).allow();
            assertEquals(0, classified.get());

            var transfer = fixture.event("Transfer");
            gate.onPreLogin(transfer);
            verify(transfer, never()).disallow(any(AsyncPlayerPreLoginEvent.Result.class), anyString());
            assertEquals(1, classified.get());

            fixture.file.set("enabled", false);
            gate.onPreLogin(fixture.event("ModuleOff"));
            assertEquals(1, classified.get());
        }
    }

    @Test void overloadDropsNewChecksAndReleasesTheReadSlotAfterFailure() throws Exception {
        var fixture = new Fixture();
        var active = new CountDownLatch(2);
        var release = new CountDownLatch(1);
        var first = new AtomicBoolean(true);
        try (var gate = fixture.gate(player -> false, (id, name) -> {
            active.countDown();
            try {
                if (!release.await(3, TimeUnit.SECONDS)) throw new SQLException("Fixture thread timeout");
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new SQLException("Interrupted", interrupted);
            }
            if (first.getAndSet(false)) throw new SQLException("private error detail");
            return new RegionalMaintenanceStore.Admission(new RegionalMaintenanceStore.State(false, "Server maintenance", 1), false);
        }); var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            var a = workers.submit(() -> gate.onPreLogin(fixture.event("One")));
            var b = workers.submit(() -> gate.onPreLogin(fixture.event("Two")));
            try {
                assertTrue(active.await(2, TimeUnit.SECONDS));
                var overloaded = fixture.event("Three");
                gate.onPreLogin(overloaded);
                verify(overloaded).disallow(AsyncPlayerPreLoginEvent.Result.KICK_OTHER, "Could not verify server access");
            } finally { release.countDown(); }
            a.get(2, TimeUnit.SECONDS);
            b.get(2, TimeUnit.SECONDS);
            verify(fixture.logger).warning("Regional login policies could not verify fresh login access (SQLException).");

            var recovered = fixture.event("Four");
            gate.onPreLogin(recovered);
            verify(recovered, never()).disallow(any(AsyncPlayerPreLoginEvent.Result.class), anyString());
        }
    }

    @Test void maintenanceAllowlistDoesNotBypassAnAccountBan() {
        var fixture = new Fixture();
        fixture.file.set("allowed-names", List.of("Whitelisted"));
        when(fixture.configs.file("modules/moderation/config.yml")).thenReturn(new YamlConfiguration());
        var event = fixture.event("WhitelistEd");
        var ban = new com.dravorax.essentialsdx.moderation.PunishmentRecord(UUID.randomUUID(), event.getUniqueId(),
                "WhitelistEd", new UUID(0, 0), "Console", com.dravorax.essentialsdx.moderation.PunishmentType.BAN,
                "Account restriction", 0L, 1L, 0L, "", "", true, 0L, "");
        try (var gate = new RegionalMaintenanceLogin(fixture.configs, fixture.messages, ignored -> false, true, null,
                (id, name, checkBan, address, checkMaintenance) -> {
                    assertTrue(checkBan);
                    assertFalse(checkMaintenance);
                    return new RegionalMaintenanceLogin.Decision(ban, null, null);
                }, fixture.logger)) {
            when(fixture.configs.file(com.dravorax.essentialsdx.moderation.PunishmentPolicy.FILE)).thenReturn(new YamlConfiguration());
            gate.onPreLogin(event);
            verify(event).disallow(AsyncPlayerPreLoginEvent.Result.KICK_BANNED, "Account restriction");
        }
    }

    @Test void configuredMaintenanceAllowlistDoesNotBypassAnIpBan() throws SQLException {
        var fixture = new Fixture();
        fixture.file.set("allowed-names", List.of("EmergencyAccount"));
        var ipFile = new YamlConfiguration();
        String template = "Connection blocked. Appeal reference: <reference>";
        ipFile.set("login-message", template);
        when(fixture.configs.file(RegionalIpBanAccess.FILE)).thenReturn(ipFile);
        var event = fixture.event("EMERGENCYACCOUNT");
        var addresses = mock(RegionalIpBanAccess.class);
        String digest = "a1".repeat(32);
        when(addresses.address(event)).thenReturn(digest);
        var reference = UUID.randomUUID();
        String message = "Connection blocked. Appeal reference: " + reference;
        when(fixture.messages.legacy(template, Map.of("reference", reference))).thenReturn(message);
        var reader = mock(RegionalMaintenanceLogin.PolicyReader.class);
        when(reader.read(event.getUniqueId(), "EMERGENCYACCOUNT", false, digest, false))
                .thenReturn(new RegionalMaintenanceLogin.Decision(null, reference, null));

        try (var gate = fixture.ipGate(id -> false, addresses, reader)) {
            gate.onPreLogin(event);
            verify(reader).read(event.getUniqueId(), "EMERGENCYACCOUNT", false, digest, false);
            verify(event).disallow(AsyncPlayerPreLoginEvent.Result.KICK_BANNED, message);
        }
    }

    @Test void existingDenialAndVerifiedHandoffNeverReadAnIpAddressOrAdmissionStorage() {
        var fixture = new Fixture();
        var addresses = mock(RegionalIpBanAccess.class);
        var reader = mock(RegionalMaintenanceLogin.PolicyReader.class);
        var checkedTransfers = new AtomicInteger();
        try (var gate = fixture.ipGate(player -> {
            checkedTransfers.incrementAndGet();
            return true;
        }, addresses, reader)) {
            var denied = fixture.event("AlreadyDenied");
            when(denied.getLoginResult()).thenReturn(AsyncPlayerPreLoginEvent.Result.KICK_OTHER);
            gate.onPreLogin(denied);
            assertEquals(0, checkedTransfers.get());
            verify(denied, never()).disallow(any(AsyncPlayerPreLoginEvent.Result.class), anyString());
            verify(denied, never()).allow();

            var handoff = fixture.event("VerifiedHandoff");
            gate.onPreLogin(handoff);
            assertEquals(1, checkedTransfers.get());
            verify(handoff, never()).disallow(any(AsyncPlayerPreLoginEvent.Result.class), anyString());
            verifyNoInteractions(addresses, reader);
        }
    }

    @Test void freshLoginWithoutAnAuthenticatedAddressIsRefusedWithoutQueryingStorage() {
        var fixture = new Fixture();
        var addresses = mock(RegionalIpBanAccess.class);
        var reader = mock(RegionalMaintenanceLogin.PolicyReader.class);
        var event = fixture.event("UnknownAddress");
        try (var gate = fixture.ipGate(player -> false, addresses, reader)) {
            gate.onPreLogin(event);
            verify(addresses).address(event);
            verify(event).disallow(AsyncPlayerPreLoginEvent.Result.KICK_OTHER, "Could not verify server access");
            verify(fixture.logger).warning("Regional login policies could not verify fresh login access (Unavailable).");
            verifyNoInteractions(reader);
        }
    }

    @Test void freshLoginWithAnAllowedForwardedAddressPassesWhenOtherPoliciesAreOff() throws SQLException {
        var fixture = new Fixture();
        fixture.file.set("enabled", false);
        var addresses = mock(RegionalIpBanAccess.class);
        var reader = mock(RegionalMaintenanceLogin.PolicyReader.class);
        var event = fixture.event("Forwarded");
        String digest = "b2".repeat(32);
        when(addresses.address(event)).thenReturn(digest);
        when(reader.read(event.getUniqueId(), "Forwarded", false, digest, false))
                .thenReturn(new RegionalMaintenanceLogin.Decision(null, null, null));

        try (var gate = fixture.ipGate(player -> false, addresses, reader)) {
            gate.onPreLogin(event);
            verify(reader).read(event.getUniqueId(), "Forwarded", false, digest, false);
            verify(event, never()).disallow(any(AsyncPlayerPreLoginEvent.Result.class), anyString());
            verifyNoInteractions(fixture.logger);
        }
    }

    @Test void saleAdmissionStillChecksFreshLoginsWithOtherPoliciesOff() throws SQLException {
        var fixture = new Fixture();
        fixture.file.set("enabled", false);
        var reader = mock(RegionalMaintenanceLogin.PolicyReader.class);
        var fresh = fixture.event("Seller");
        var transfer = fixture.event("Transfer");
        String template = "<orange>An unresolved sale must be reviewed on its original worker.</orange>";
        String denial = "An unresolved sale must be reviewed on its original worker.";
        when(fixture.messages.legacy(template, Map.of())).thenReturn(denial);
        when(reader.read(fresh.getUniqueId(), "Seller", false, null, false))
                .thenReturn(new RegionalMaintenanceLogin.Decision(null, null, null, true));
        try (var gate = new RegionalMaintenanceLogin(fixture.configs, fixture.messages,
                transfer.getUniqueId()::equals, false, null, true, reader, fixture.logger)) {
            gate.onPreLogin(fresh);
            verify(fresh).disallow(AsyncPlayerPreLoginEvent.Result.KICK_OTHER, denial);

            gate.onPreLogin(transfer);
            verify(transfer, never()).disallow(any(AsyncPlayerPreLoginEvent.Result.class), anyString());
            verify(reader).read(fresh.getUniqueId(), "Seller", false, null, false);
            verifyNoMoreInteractions(reader);
        }
    }

    @Test void freshLoginWithAnUnresolvedForeignKitIsRefusedWithOtherPoliciesOff() throws SQLException {
        var fixture = new Fixture();
        fixture.file.set("enabled", false);
        var reader = mock(RegionalMaintenanceLogin.PolicyReader.class);
        var player = fixture.event("KitPlayer");
        String denial = "An unresolved kit delivery must be reviewed on its original worker.";
        when(fixture.messages.legacy("<orange>" + denial + "</orange>", Map.of())).thenReturn(denial);
        when(reader.read(player.getUniqueId(), "KitPlayer", false, null, false))
                .thenReturn(new RegionalMaintenanceLogin.Decision(null, null, null, false, true));
        try (var gate = new RegionalMaintenanceLogin(fixture.configs, fixture.messages,
                ignored -> false, false, null, true, reader, fixture.logger)) {
            gate.onPreLogin(player);
            verify(player).disallow(AsyncPlayerPreLoginEvent.Result.KICK_OTHER, denial);
        }
    }

    @Test void connectionAddressMustDifferFromTheProxyEvenForMappedIpv6() throws Exception {
        var proxy = InetAddress.getByAddress(new byte[] {127, 0, 0, 1});
        var client = InetAddress.getByAddress(new byte[] {(byte) 192, 0, 2, 8});
        var wildcard = InetAddress.getByAddress(new byte[4]);
        var multicast = InetAddress.getByAddress(new byte[] {(byte) 224, 0, 0, 1});
        byte[] mapped = new byte[16];
        mapped[10] = mapped[11] = (byte) 0xff;
        System.arraycopy(proxy.getAddress(), 0, mapped, 12, 4);
        var mappedProxy = Inet6Address.getByAddress(null, mapped, -1);

        assertTrue(RegionalIpBanAccess.distinctAddress(client, proxy));
        assertFalse(RegionalIpBanAccess.distinctAddress(proxy, proxy));
        assertFalse(RegionalIpBanAccess.distinctAddress(mappedProxy, proxy));
        assertFalse(RegionalIpBanAccess.distinctAddress(wildcard, proxy));
        assertFalse(RegionalIpBanAccess.distinctAddress(multicast, proxy));
        assertFalse(RegionalIpBanAccess.distinctAddress(client, null));
        assertFalse(RegionalIpBanAccess.distinctAddress(null, proxy));
    }

    private static final class Fixture {
        final ConfigurationManager configs = mock(ConfigurationManager.class);
        final MessageService messages = mock(MessageService.class);
        final Logger logger = mock(Logger.class);
        final YamlConfiguration file = new YamlConfiguration();

        Fixture() {
            when(configs.file(RegionalMaintenanceCommands.FILE)).thenReturn(file);
            when(messages.legacy(anyString(), anyMap())).thenAnswer(call ->
                    call.<Map<String, ?>>getArgument(1).get("reason") instanceof String reason
                            ? reason : "Could not verify server access");
        }

        RegionalMaintenanceLogin gate(Predicate<UUID> transfer, RegionalMaintenanceLogin.AdmissionReader sql) {
            return new RegionalMaintenanceLogin(configs, messages, transfer, sql, logger);
        }

        RegionalMaintenanceLogin ipGate(Predicate<UUID> transfer, RegionalIpBanAccess addresses,
                                        RegionalMaintenanceLogin.PolicyReader sql) {
            return new RegionalMaintenanceLogin(configs, messages, transfer, false, addresses, sql, logger);
        }

        AsyncPlayerPreLoginEvent event(String name) {
            var event = mock(AsyncPlayerPreLoginEvent.class);
            when(event.getUniqueId()).thenReturn(UUID.randomUUID());
            when(event.getName()).thenReturn(name);
            when(event.getLoginResult()).thenReturn(AsyncPlayerPreLoginEvent.Result.ALLOWED);
            return event;
        }
    }
}

