package com.dravorax.essentialsdx.regional;

import com.dravora.multiregion.api.DravoraMultiRegionApi;
import com.dravora.multiregion.api.model.LogicalLocation;
import com.dravora.multiregion.api.model.Region;
import com.dravora.multiregion.api.model.RegionStatus;
import com.dravora.multiregion.api.network.NetworkPlayer;
import com.dravora.multiregion.api.network.NetworkPlayerService;
import com.dravora.multiregion.api.network.TeleportRequest;
import com.dravora.multiregion.api.network.TeleportRequestKind;
import com.dravora.multiregion.api.network.TeleportRequestListener;
import com.dravora.multiregion.api.network.TeleportRequestResult;
import com.dravora.multiregion.api.network.TeleportRequestService;
import com.dravora.multiregion.api.player.FencedPlayerWrite;
import com.dravora.multiregion.api.player.PlayerAuthorityService;
import com.dravora.multiregion.api.region.RegionService;
import com.dravora.multiregion.api.teleport.TeleportResult;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class RegionalNetworkTpaTest {
    private static final String SOURCE_WORKER = "eu-survival";
    private static final String TARGET_WORKER = "za-survival";
    private static final String PROVIDER = "essentialsdx";
    private static final Instant NOW = Instant.parse("2026-11-25T12:00:00Z");
    private static final UUID ALICE = UUID.randomUUID();
    private static final UUID BOB = UUID.randomUUID();
    private static final UUID CAROL = UUID.randomUUID();

    private static final class Fixture implements AutoCloseable {
        final DravoraMultiRegionApi api = mock(DravoraMultiRegionApi.class);
        final NetworkPlayerService directory = mock(NetworkPlayerService.class);
        final TeleportRequestService requests = mock(TeleportRequestService.class);
        final PlayerAuthorityService authority = mock(PlayerAuthorityService.class);
        final RegionService regions = mock(RegionService.class);
        final PlatformScheduler scheduler = mock(PlatformScheduler.class);
        final MessageService messages = mock(MessageService.class);
        final ConfigurationManager configs = mock(ConfigurationManager.class);
        final RegionalTravel travel = mock(RegionalTravel.class);
        final RegionalNetworkConsent consent = mock(RegionalNetworkConsent.class);
        final AutoCloseable registration = mock(AutoCloseable.class);
        final LogicalLocation targetPoint = mock(LogicalLocation.class);
        final Region southAfrica = new Region("za", "South Africa", "survival", RegionStatus.ONLINE, 1, 1);
        final Player alice = mock(Player.class), bob = mock(Player.class);
        final AtomicReference<Player> owner = new AtomicReference<>();
        final AtomicReference<TeleportRequestListener> listener = new AtomicReference<>();
        final RegionalNetworkTpa adapter;
        final MockedStatic<Bukkit> bukkit;

        Fixture() throws Exception {
            var settingsFile = RegionalSettingsTest.defaults();
            settingsFile.set("enabled", true);
            settingsFile.set("server-id", SOURCE_WORKER);
            var defaults = new YamlConfiguration();
            when(configs.file(anyString())).thenReturn(defaults);
            when(configs.file(RegionalSettings.FILE)).thenReturn(settingsFile);
            when(api.network()).thenReturn(directory);
            when(api.teleportRequests()).thenReturn(requests);
            when(api.authority()).thenReturn(authority);
            when(api.regions()).thenReturn(regions);
            when(directory.available()).thenReturn(true);
            when(requests.available()).thenReturn(true);
            when(requests.listen(any())).thenAnswer(call -> { listener.set(call.getArgument(0)); return registration; });
            when(regions.cachedRegion("za")).thenReturn(Optional.of(southAfrica));
            when(regions.regionFor(targetPoint)).thenReturn(done(Optional.of(southAfrica)));
            when(requests.outgoing(any())).thenReturn(done(Optional.empty()));
            when(consent.approve(any(), any())).thenReturn(done(true));
            when(consent.claim(any(), any())).thenReturn(done(true));
            bind(alice, ALICE, "Alice");
            bind(bob, BOB, "Bob");
            doAnswer(call -> {
                Player actor = call.getArgument(0);
                actor(actor, call.getArgument(1));
                return null;
            }).when(scheduler).runEntity(any(), any(), any());
            bukkit = mockStatic(Bukkit.class);
            bukkit.when(() -> Bukkit.getPlayer(ALICE)).thenReturn(alice);
            bukkit.when(() -> Bukkit.getPlayer(BOB)).thenReturn(bob);
            adapter = new RegionalNetworkTpa(api, RegionalSettings.parse(settingsFile), scheduler, messages, configs,
                    travel, consent, Clock.fixed(NOW, ZoneOffset.UTC));
        }

        private void bind(Player player, UUID id, String name) {
            when(player.getUniqueId()).thenReturn(id);
            when(player.getName()).thenReturn(name);
            when(player.isOnline()).thenReturn(true);
            when(player.hasPermission(anyString())).thenAnswer(call -> {
                assertSame(player, owner.get(), "Permission check must run on the actor's owner");
                return true;
            });
            when(player.canSee(any(Player.class))).thenAnswer(call -> {
                assertSame(player, owner.get(), "Visibility check must run on the viewer's owner");
                return true;
            });
            when(authority.currentWrite(id)).thenReturn(Optional.of(new FencedPlayerWrite(UUID.randomUUID(), SOURCE_WORKER, "eu", 1, 0)));
        }

        void actor(Player player, Runnable action) {
            Player previous = owner.getAndSet(player);
            try { action.run(); }
            finally { owner.set(previous); }
        }

        NetworkPlayer remoteBob() { return new NetworkPlayer(BOB, "Bob", TARGET_WORKER, "za", targetPoint, false); }

        @Override public void close() {
            adapter.close();
            bukkit.close();
        }
    }

    private static TeleportRequest invite(TeleportRequestKind kind, UUID sender, String name, String provider) {
        return invite(kind, sender, name, provider, NOW.minusSeconds(1));
    }

    private static TeleportRequest invite(TeleportRequestKind kind, UUID sender, String name, String provider, Instant created) {
        return new TeleportRequest(UUID.randomUUID(), kind, sender, name, SOURCE_WORKER,
                BOB, "Bob", TARGET_WORKER, provider, created, created.plusSeconds(60));
    }

    private static <T> CompletableFuture<T> done(T value) { return CompletableFuture.completedFuture(value); }

    @Test void remoteRequestUsesTheSdkAndShowsTheLiteralRegionLabel() throws Exception {
        try (var f = new Fixture()) {
            f.bukkit.when(() -> Bukkit.getPlayer(BOB)).thenReturn(null);
            var request = invite(TeleportRequestKind.TPAHERE, ALICE, "Alice", PROVIDER);
            when(f.directory.find("bob")).thenReturn(done(Optional.of(f.remoteBob())));
            when(f.requests.send(ALICE, "Bob", TeleportRequestKind.TPAHERE, TeleportRequestService.DEFAULT_TIME_TO_LIVE, PROVIDER))
                    .thenReturn(done(TeleportRequestResult.of(TeleportRequestResult.Status.SENT, request, "ignored by plugin")));
            f.actor(f.alice, () -> f.adapter.request(f.alice, "bob", true));
            verify(f.requests).send(ALICE, "Bob", TeleportRequestKind.TPAHERE, TeleportRequestService.DEFAULT_TIME_TO_LIVE, PROVIDER);
            verify(f.messages).sendRaw(eq(f.alice), anyString(), argThat(fields -> "South Africa".equals(fields.get("region")) && "Bob".equals(fields.get("player"))));
        }
    }

    @Test void cancellingDuringLookupPreventsTheQueuedSend() throws Exception {
        try (var f = new Fixture()) {
            var lookup = new CompletableFuture<Optional<NetworkPlayer>>();
            when(f.directory.find("Bob")).thenReturn(lookup);
            f.actor(f.alice, () -> f.adapter.request(f.alice, "Bob", false));
            f.actor(f.alice, () -> f.adapter.cancel(f.alice));
            lookup.complete(Optional.of(f.remoteBob()));
            verify(f.requests, never()).send(any(), anyString(), any(), any(), anyString());
            verify(f.travel).cancel(f.alice);
        }
    }

    @Test void cancellingDuringSdkSendWaitsForCommitBeforeWithdrawing() throws Exception {
        try (var f = new Fixture()) {
            var sending = new CompletableFuture<TeleportRequestResult>();
            var request = invite(TeleportRequestKind.TPA, ALICE, "Alice", PROVIDER);
            when(f.directory.find("Bob")).thenReturn(done(Optional.of(f.remoteBob())));
            when(f.requests.send(eq(ALICE), anyString(), any(), any(), eq(PROVIDER))).thenReturn(sending);
            when(f.requests.outgoing(ALICE)).thenReturn(done(Optional.of(request)));
            when(f.requests.cancel(ALICE)).thenReturn(done(TeleportRequestResult.of(TeleportRequestResult.Status.CANCELLED, request, "")));
            var acceptedDuringCancellation = invite(TeleportRequestKind.TPA, ALICE, "Alice", PROVIDER, NOW.plusMillis(1));
            doAnswer(call -> {
                assertTrue(f.listener.get().move(acceptedDuringCancellation, ALICE, f.targetPoint));
                return null;
            }).when(f.travel).cancel(f.alice);
            f.actor(f.alice, () -> f.adapter.request(f.alice, "Bob", false));
            f.actor(f.alice, () -> f.adapter.cancel(f.alice));
            verify(f.requests, never()).cancel(any());
            verify(f.consent, never()).claim(any(), any());
            sending.complete(TeleportRequestResult.of(TeleportRequestResult.Status.SENT, request, ""));
            verify(f.requests, times(1)).cancel(ALICE);
            verify(f.messages, never()).sendRaw(eq(f.alice), contains("Request sent"), anyMap());
        }
    }

    @Test void acceptsOnlyAnUnambiguousOwnedInvitationWithPermissionStillHeld() throws Exception {
        try (var f = new Fixture()) {
            var own = invite(TeleportRequestKind.TPA, ALICE, "Alice", PROVIDER);
            var thirdParty = invite(TeleportRequestKind.TPA, CAROL, "Carol", "another-provider");
            when(f.requests.incoming(BOB)).thenReturn(done(List.of(own, thirdParty)));
            when(f.requests.accept(BOB, "Alice")).thenReturn(done(TeleportRequestResult.of(TeleportRequestResult.Status.ACCEPTED, own, "")));
            f.actor(f.bob, () -> f.adapter.respond(f.bob, "Carol", true));
            verify(f.requests, never()).accept(any(), anyString());
            f.actor(f.bob, () -> f.adapter.respond(f.bob, null, true));
            verify(f.requests).accept(BOB, "Alice");

            var incoming = new CompletableFuture<List<TeleportRequest>>();
            when(f.requests.incoming(BOB)).thenReturn(incoming);
            f.actor(f.bob, () -> f.adapter.respond(f.bob, "Alice", false));
            doReturn(false).when(f.bob).hasPermission("essentialsdx.command.tpa");
            incoming.complete(List.of(own));
            verify(f.requests, never()).deny(any(), anyString());
        }
    }

    @Test void callbackKeepsOwnMovementOnTheOwnerAndDispatchesToTheLiveTargetUuid() throws Exception {
        try (var f = new Fixture()) {
            f.bukkit.when(() -> Bukkit.getPlayer(ALICE)).thenReturn(null);
            var request = invite(TeleportRequestKind.TPAHERE, ALICE, "Alice", PROVIDER);
            var guard = new AtomicReference<BooleanSupplier>();
            var dispatch = new AtomicReference<Supplier<CompletionStage<TeleportResult>>>();
            doAnswer(call -> {
                assertSame(f.bob, f.owner.get());
                guard.set(call.getArgument(4));
                dispatch.set(call.getArgument(5));
                return null;
            }).when(f.travel).networkTpa(eq(f.bob), eq(f.targetPoint), eq("za"), eq(true), any(), any());
            var result = new TeleportResult(TeleportResult.Status.TRANSFER_STARTED, Optional.of(UUID.randomUUID()), "TRANSFER_STARTED", "");
            when(f.directory.teleportToPlayer(BOB, ALICE, PROVIDER, "ESSENTIALSDX_TPAHERE")).thenReturn(done(result));
            assertTrue(f.listener.get().move(request, BOB, f.targetPoint));
            assertTrue(f.listener.get().move(request, BOB, f.targetPoint));
            verify(f.travel, times(1)).networkTpa(eq(f.bob), eq(f.targetPoint), eq("za"), eq(true), any(), any());
            verify(f.directory, never()).teleportToPlayer(any(), any(), anyString(), anyString());
            f.actor(f.bob, () -> {
                assertTrue(guard.get().getAsBoolean());
                assertSame(result, dispatch.get().get().toCompletableFuture().join());
            });
            verify(f.directory).teleportToPlayer(BOB, ALICE, PROVIDER, "ESSENTIALSDX_TPAHERE");
            assertFalse(f.listener.get().move(invite(TeleportRequestKind.TPA, ALICE, "Alice", "foreign"), ALICE, f.targetPoint));
            assertTrue(f.listener.get().move(request, ALICE, f.targetPoint));
            verifyNoMoreInteractions(f.travel);
        }
    }

    @Test void replacementWithOppositeDirectionCannotMoveBeforeTheSdkAcceptResult() throws Exception {
        try (var f = new Fixture()) {
            var reviewed = invite(TeleportRequestKind.TPA, ALICE, "Alice", PROVIDER);
            var replacement = invite(TeleportRequestKind.TPAHERE, ALICE, "Alice", PROVIDER);
            when(f.requests.incoming(BOB)).thenReturn(done(List.of(reviewed)));
            when(f.consent.claim(eq(replacement), any())).thenReturn(done(false));
            when(f.requests.accept(BOB, "Alice")).thenAnswer(call -> {
                assertTrue(f.listener.get().move(replacement, BOB, f.targetPoint));
                return done(TeleportRequestResult.of(TeleportRequestResult.Status.ACCEPTED, replacement, ""));
            });
            f.actor(f.bob, () -> f.adapter.respond(f.bob, "Alice", true));
            verify(f.consent).approve(eq(reviewed), any());
            verify(f.consent).claim(eq(replacement), any());
            verifyNoInteractions(f.travel);
        }
    }

    @Test void cancellingAfterTheSdkConsumedOutgoingStopsTheLateMoveWithoutBlockingNewInvitations() throws Exception {
        try (var f = new Fixture()) {
            var accepted = invite(TeleportRequestKind.TPA, ALICE, "Alice", PROVIDER);
            f.actor(f.alice, () -> f.adapter.cancel(f.alice));
            verify(f.requests).outgoing(ALICE);
            verify(f.travel).cancel(f.alice);
            assertTrue(f.listener.get().move(accepted, ALICE, f.targetPoint));
            verify(f.consent, never()).claim(any(), any());
            verify(f.travel, never()).networkTpa(any(), any(), anyString(), anyBoolean(), any(), any());

            var newer = invite(TeleportRequestKind.TPA, ALICE, "Alice", PROVIDER, NOW.plusMillis(1));
            assertTrue(f.listener.get().move(newer, ALICE, f.targetPoint));
            verify(f.consent).claim(eq(newer), any());
            verify(f.travel).networkTpa(eq(f.alice), eq(f.targetPoint), eq("za"), eq(false), any(), any());
        }
    }

    @Test void localVisibilityAndSessionAreRecheckedBeforeHandoff() throws Exception {
        try (var f = new Fixture()) {
            var request = invite(TeleportRequestKind.TPA, ALICE, "Alice", PROVIDER);
            var guard = new AtomicReference<BooleanSupplier>();
            doAnswer(call -> { guard.set(call.getArgument(4)); return null; })
                    .when(f.travel).networkTpa(eq(f.alice), any(), anyString(), eq(false), any(), any());
            assertTrue(f.listener.get().move(request, ALICE, f.targetPoint));
            f.actor(f.alice, () -> assertTrue(guard.get().getAsBoolean()));
            doReturn(false).when(f.alice).canSee(f.bob);
            f.actor(f.alice, () -> assertFalse(guard.get().getAsBoolean()));
            doReturn(true).when(f.alice).canSee(f.bob);
            f.bukkit.when(() -> Bukkit.getPlayer(BOB)).thenReturn(null);
            f.actor(f.alice, () -> assertFalse(guard.get().getAsBoolean()));
        }
    }

    @Test void closeRetiresPendingCommandsAndStaleCallbacks() throws Exception {
        try (var f = new Fixture()) {
            var lookup = new CompletableFuture<Optional<NetworkPlayer>>();
            when(f.directory.find("Bob")).thenReturn(lookup);
            f.actor(f.alice, () -> f.adapter.request(f.alice, "Bob", false));
            f.adapter.close();
            lookup.complete(Optional.of(f.remoteBob()));
            assertTrue(f.listener.get().move(invite(TeleportRequestKind.TPA, ALICE, "Alice", PROVIDER), ALICE, f.targetPoint));
            verify(f.registration, times(1)).close();
            verify(f.requests, never()).send(any(), anyString(), any(), any(), anyString());
            verifyNoInteractions(f.travel);
        }
    }
}
