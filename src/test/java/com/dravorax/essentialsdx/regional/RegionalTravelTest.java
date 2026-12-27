package com.dravorax.essentialsdx.regional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import com.dravora.multiregion.api.*;
import com.dravora.multiregion.api.model.*;
import com.dravora.multiregion.api.player.*;
import com.dravora.multiregion.api.region.*;
import com.dravora.multiregion.api.teleport.*;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.VoxelShape;
import org.junit.jupiter.api.Test;

class RegionalTravelTest {
    private static final class Fixture implements AutoCloseable {
        final DravoraMultiRegionApi api = mock(DravoraMultiRegionApi.class);
        final PlayerAuthorityService authority = mock(PlayerAuthorityService.class);
        final RegionService regions = mock(RegionService.class);
        final TeleportService teleports = mock(TeleportService.class);
        final RegionalLedger ledger = mock(RegionalLedger.class);
        final MessageService messages = mock(MessageService.class);
        final PlatformScheduler scheduler = mock(PlatformScheduler.class);
        final ConfigurationManager configs = mock(ConfigurationManager.class);
        final Player player = mock(Player.class);
        final World world = mock(World.class);
        final ThreadLocal<Boolean> actorOwner = ThreadLocal.withInitial(() -> false);
        final PlayerWriteQueue writes = new PlayerWriteQueue();
        final CompletableFuture<TeleportResult> response = new CompletableFuture<>();
        final CompletableFuture<ResolvedTeleport> submitted = new CompletableFuture<>();
        final CompletableFuture<Void> finalized = new CompletableFuture<>();
        final AtomicReference<Optional<FencedPlayerWrite>> owner = new AtomicReference<>();
        final List<Runnable> later = new CopyOnWriteArrayList<>();
        final AtomicBoolean frozen = new AtomicBoolean();
        final RegionalSettings settings; final RegionalTravel travel; final RegionalSettings.Destination choice;
        Fixture(int delay) throws Exception { this(delay, null); }
        Fixture(int delay, RegionalTravel.NetworkRtpSearch networkRtp) throws Exception { this(delay, networkRtp, ""); }
        Fixture(int delay, RegionalTravel.NetworkRtpSearch networkRtp, String cardPermission) throws Exception {
            actorOwner.set(true);
            var file = RegionalSettingsTest.defaults(); file.set("enabled", true); file.set("destinations.eu-overworld.enabled", true); file.set("teleport.delay-seconds", delay);
            file.set("destinations.eu-overworld.permission", cardPermission);
            settings = RegionalSettings.parse(file); choice = settings.destinations().get("eu-overworld");
            var module = new YamlConfiguration(); module.set("enabled", true);
            when(configs.file(anyString())).thenReturn(module); when(configs.file(RegionalSettings.FILE)).thenReturn(file);
            when(api.authority()).thenReturn(authority); when(api.regions()).thenReturn(regions); when(api.teleports()).thenReturn(teleports);
            UUID id = UUID.randomUUID(); when(player.getUniqueId()).thenReturn(id); when(player.isOnline()).thenReturn(true);
            when(player.hasPermission(anyString())).thenAnswer(call -> { assertTrue(actorOwner.get(),"Permission provider read off actor owner"); return true; });
            when(world.getUID()).thenReturn(UUID.randomUUID()); when(player.getLocation()).thenReturn(new Location(world, 0, 65, 0));
            owner.set(Optional.of(new FencedPlayerWrite(UUID.randomUUID(), settings.serverId(), "eu", 1, 0)));
            when(authority.currentWrite(id)).thenAnswer(call -> owner.get());
            when(regions.regionFor(any())).thenReturn(CompletableFuture.completedFuture(Optional.of(new Region("eu", "Europe", "survival", RegionStatus.ONLINE, 1, 1))));
            when(regions.serverFor(any())).thenReturn(CompletableFuture.completedFuture(Optional.of(new RegionalServer("eu-survival", "eu", "proxy", "Proxy", RegionalServer.Status.ONLINE, 1, 50))));
            when(ledger.begin(any(), any(), any(), anyString(), anyString(), anyString(), anyInt(), anyInt())).thenReturn(true);
            when(ledger.begin(any(), any(), any(), anyString(), anyString(), anyString(), anyInt(), anyInt(), eq(true))).thenReturn(true);
            doAnswer(call->{if("LOCAL_COMPLETED".equals(call.getArgument(4)))finalized.complete(null);return null;}).when(ledger).state(any(),any(),any(),anyString(),anyString());
            when(teleports.requestResolved(eq(id), any())).thenAnswer(call -> { submitted.complete(call.getArgument(1)); return response; });
            doAnswer(call -> { boolean previous=actorOwner.get(); actorOwner.set(true); try { ((Runnable) call.getArgument(1)).run(); } finally { actorOwner.set(previous); } return null; }).when(scheduler).runEntity(any(), any(), any());
            doAnswer(call -> { later.add(call.getArgument(1)); return null; }).when(scheduler).runLaterEntity(any(), any(), any(), anyLong());
            travel = new RegionalTravel(api, settings, configs, scheduler, messages, ledger, writes, networkRtp, ignored -> frozen.get());
        }
        void mapWorld() {
            when(world.getName()).thenReturn(settings.worlds().get("survival"));
            when(world.getEnvironment()).thenReturn(World.Environment.NORMAL);
        }
        void returnTerrain() {
            mapWorld();
            when(scheduler.ownsChunk(eq(world), anyInt(), anyInt())).thenReturn(true);
            when(world.isChunkLoaded(anyInt(), anyInt())).thenReturn(true);
            when(world.getMinHeight()).thenReturn(-64);
            when(world.getMaxHeight()).thenReturn(320);
            var border = mock(WorldBorder.class);
            when(world.getWorldBorder()).thenReturn(border);
            when(border.getCenter()).thenReturn(new Location(world, 0, 0, 0));
            when(border.getSize()).thenReturn(1000.0);
            Block stone = block(Material.STONE, new BoundingBox(0, 0, 0, 1, 1, 1));
            Block air = block(Material.AIR);
            when(world.getBlockAt(anyInt(), anyInt(), anyInt()))
                    .thenAnswer(call -> call.<Integer>getArgument(1) == 64 ? stone : air);
        }
        private static Block block(Material material, BoundingBox... boxes) {
            var block = mock(Block.class);
            var shape = mock(VoxelShape.class);
            when(block.getType()).thenReturn(material);
            when(block.getCollisionShape()).thenReturn(shape);
            when(shape.getBoundingBoxes()).thenReturn(List.of(boxes));
            return block;
        }
        @Override public void close() { travel.close(); writes.close(); }
    }
    @Test void freezeBlocksNewTravelBeforeReservationAndLocalMovementBeforeLocationReads() throws Exception {
        try (var f = new Fixture(0)) {
            f.frozen.set(true);
            f.travel.choose(f.player, "SPAWN", f.choice);
            assertFalse(f.travel.canMove(f.player, "top"));
            assertEquals(0, f.travel.active());
            verify(f.messages, times(2)).send(f.player, "moderation.freeze-travel");
            verifyNoInteractions(f.ledger, f.teleports);
        }
    }

    @Test void freezeAfterDurableSubmissionRejectsTravelBeforeSdkDispatch() throws Exception {
        try (var f = new Fixture(0)) {
            var rejected = new CompletableFuture<Void>();
            doAnswer(call -> {
                String next = call.getArgument(4);
                if (next.equals("SUBMITTED")) f.frozen.set(true);
                if (next.equals("REJECTED")) rejected.complete(null);
                return null;
            }).when(f.ledger).state(any(), any(), any(), anyString(), anyString());
            f.travel.choose(f.player, "SPAWN", f.choice);
            rejected.get(10, TimeUnit.SECONDS);
            assertEquals(0, f.travel.active());
            verifyNoInteractions(f.teleports);
            verify(f.messages).send(f.player, "moderation.freeze-travel-cancelled");
        }
    }

    @Test void localCompletionAlwaysUsesSdkSafeFlagAndPersistsOnlyAfterRealCompletion() throws Exception {
        try (var f = new Fixture(0)) {
            f.travel.choose(f.player, "SPAWN", f.choice);
            var request=f.submitted.get(10,TimeUnit.SECONDS);
            assertTrue(request.requireSafeBlock()); assertEquals("essentialsdx",request.providerId()); assertEquals("ESSENTIALSDX_SPAWN",request.cause());
            verify(f.ledger, never()).state(any(), any(), any(), anyString(), eq("LOCAL_COMPLETED"));
            f.response.complete(new TeleportResult(TeleportResult.Status.LOCAL_COMPLETED, Optional.empty(), "COMPLETED", ""));
            f.finalized.get(10,TimeUnit.SECONDS);
            verify(f.ledger).state(any(), any(), any(), eq("SUBMITTED"), eq("LOCAL_COMPLETED"));
            verify(f.player, never()).teleport(any(Location.class));
        }
    }
    @Test void disconnectReleasesSubmittedJourneyWithoutCancellingItsDurableHandoff() throws Exception {
        try (var f = new Fixture(0)) {
            f.travel.choose(f.player, "SPAWN", f.choice);
            f.submitted.get(10, TimeUnit.SECONDS);
            f.travel.retire(f.player.getUniqueId());
            assertEquals(0, f.travel.active());
            f.owner.set(Optional.empty());
            f.response.complete(new TeleportResult(TeleportResult.Status.TRANSFER_STARTED,
                    Optional.of(UUID.randomUUID()), "TRANSFER_STARTED", ""));
            verify(f.ledger, times(1)).state(any(), any(), any(), eq("READY"), eq("SUBMITTED"));
            verify(f.ledger, never()).state(any(), any(), any(), eq("SUBMITTED"), anyString());
        }
    }

    @Test void transferStartedDoesNotPublishArrivalOrWriteWithFrozenAuthority() throws Exception {
        try (var f = new Fixture(0)) {
            f.travel.choose(f.player, "SPAWN", f.choice); f.submitted.get(10,TimeUnit.SECONDS);
            f.owner.set(Optional.empty()); f.response.complete(new TeleportResult(TeleportResult.Status.TRANSFER_STARTED, Optional.of(UUID.randomUUID()), "TRANSFER_STARTED", ""));
            f.writes.submit(f.player.getUniqueId(), () -> null).get(3, TimeUnit.SECONDS);
            verify(f.ledger, times(1)).state(any(), any(), any(), eq("READY"), eq("SUBMITTED"));
            verify(f.ledger, never()).state(any(), any(), any(), eq("SUBMITTED"), anyString()); assertEquals(0, f.travel.active());
        }
    }
    @Test void ordinaryPlayerAndMissingAuthorityCannotAdmitAnyOperation() throws Exception {
        try (var f = new Fixture(0)) {
            when(f.player.hasPermission("essentialsdx.command.spawn")).thenReturn(false); f.travel.choose(f.player, "SPAWN", f.choice);
            when(f.player.hasPermission("essentialsdx.command.spawn")).thenReturn(true); f.owner.set(Optional.empty()); f.travel.choose(f.player, "SPAWN", f.choice);
            verifyNoInteractions(f.ledger, f.teleports);
        }
    }
    @Test void retiredOriginWorldCannotStrandACountdown() throws Exception {
        try(var f=new Fixture(1)) {
            var retired=new AtomicBoolean();
            Location origin=new Location(f.world,0,65,0) {
                @Override public Location clone() {
                    return new Location(f.world,0,65,0) {
                        @Override public World getWorld() {
                            if(retired.get())throw new IllegalArgumentException("World unloaded");
                            return super.getWorld();
                        }
                    };
                }
            };
            when(f.player.getLocation()).thenReturn(origin);f.travel.choose(f.player,"SPAWN",f.choice);
            f.writes.submit(f.player.getUniqueId(),()->null).get(10,TimeUnit.SECONDS); assertEquals(1,f.later.size());
            var nextWorld=mock(World.class);when(nextWorld.getUID()).thenReturn(UUID.randomUUID());
            when(f.player.getLocation()).thenReturn(new Location(nextWorld,0,65,0));retired.set(true);
            assertDoesNotThrow(()->f.later.getFirst().run());assertEquals(0,f.travel.active());verifyNoInteractions(f.teleports);
        }
    }
    @Test void failedOriginCaptureReleasesAdmissionInsteadOfExhaustingTheWorker() throws Exception {
        try(var f=new Fixture(0)) {
            when(f.player.getLocation()).thenThrow(new IllegalArgumentException("World unloaded"));
            for(int i=0;i<70;i++)assertDoesNotThrow(()->f.travel.choose(f.player,"SPAWN",f.choice));
            assertEquals(0,f.travel.active());verifyNoInteractions(f.ledger,f.teleports);
            doAnswer(call->new Location(f.world,0,65,0)).when(f.player).getLocation();
            f.travel.choose(f.player,"SPAWN",f.choice);assertTrue(f.submitted.get(10,TimeUnit.SECONDS).requireSafeBlock());
        }
    }
    @Test void movingOutAndBackBetweenCountdownTicksStillCancelsButRotationDoesNot() throws Exception {
        try(var f=new Fixture(1)) {
            f.travel.choose(f.player,"SPAWN",f.choice);f.writes.submit(f.player.getUniqueId(),()->null).get(10,TimeUnit.SECONDS);
            f.travel.onMove(f.player,new Location(f.world,0,65,0,90,20));assertEquals(1,f.travel.active());
            f.travel.onMove(f.player,new Location(f.world,1,65,0));assertEquals(0,f.travel.active());
            f.travel.onMove(f.player,new Location(f.world,0,65,0));f.later.getFirst().run();verifyNoInteractions(f.teleports);
        }
    }
    @Test void fractionalConsentDestinationNeverReachesSdkHandoff() throws Exception {
        try(var f=new Fixture(0)) {
            f.travel.tpa(f.player,new RegionalSettings.Point("survival",8.5,64.5,8.5,0,0),"eu",false,()->true);
            f.writes.submit(f.player.getUniqueId(),()->null).get(3,TimeUnit.SECONDS);
            verifyNoInteractions(f.teleports,f.regions);
            assertEquals(0,f.travel.active());
        }
    }
    @Test void tpaRefusesAnInvalidTargetBeforeOpeningATravelRecord() throws Exception {
        try (var f = new Fixture(0)) {
            f.travel.tpa(f.player, new RegionalSettings.Point("survival", 8.5, 65, 8.5, 0, 0), "eu", false, () -> false);
            assertEquals(0, f.travel.active());
            verifyNoInteractions(f.ledger, f.regions, f.teleports);
        }
    }

    @Test void tpaRetestsTargetOnTheMoverOwnerDuringCountdownAndAfterSubmissionWrite() throws Exception {
        for (boolean lossDuringCountdown : List.of(true, false)) {
            try (var f = new Fixture(lossDuringCountdown ? 1 : 0)) {
                var targetAvailable = new AtomicBoolean(true);
                var menu = new YamlConfiguration();
                menu.set("messages.cancelled", "CANCELLED_TPA");
                when(f.configs.file("modules/multiregion/menu.yml")).thenReturn(menu);
                if (!lossDuringCountdown) {
                    doAnswer(call -> {
                        targetAvailable.set(false);
                        return null;
                    }).when(f.ledger).state(any(), any(), any(), eq("READY"), eq("SUBMITTED"));
                }
                f.travel.tpa(f.player, new RegionalSettings.Point("survival", 8.5, 65, 8.5, 0, 0), "eu", false, () -> {
                    assertTrue(f.actorOwner.get(), "Target guard read off mover owner");
                    return targetAvailable.get();
                });
                if (lossDuringCountdown) {
                    f.writes.submit(f.player.getUniqueId(), () -> null).get(3, TimeUnit.SECONDS);
                    assertEquals(1, f.later.size());
                    targetAvailable.set(false);
                    f.later.getFirst().run();
                }
                verify(f.messages, timeout(3000)).sendRaw(f.player, "CANCELLED_TPA");
                verifyNoInteractions(f.teleports);
                assertEquals(0, f.travel.active());
            }
        }
    }

    @Test void storageFailureIsNotMisreportedAsAnRtpCooldown() throws Exception {
        for (boolean failure : List.of(true,false)) try (var f = new Fixture(0)) {
            var menu = new YamlConfiguration(); menu.set("messages.storage", "STORAGE_FAILURE"); menu.set("messages.cooldown", "WAIT_FOR_COOLDOWN");
            when(f.configs.file("modules/multiregion/menu.yml")).thenReturn(menu);
            if (failure) when(f.ledger.begin(any(),any(),any(),anyString(),anyString(),anyString(),anyInt(),anyInt())).thenThrow(new IllegalStateException("Database unavailable"));
            else when(f.ledger.begin(any(),any(),any(),anyString(),anyString(),anyString(),anyInt(),anyInt())).thenReturn(false);
            f.travel.choose(f.player,"RTP",f.choice);
            verify(f.messages,timeout(3000)).sendRaw(f.player,failure ? "STORAGE_FAILURE" : "WAIT_FOR_COOLDOWN");
            verify(f.messages,never()).sendRaw(f.player,failure ? "WAIT_FOR_COOLDOWN" : "STORAGE_FAILURE");
            verifyNoInteractions(f.teleports);
        }
    }
    @Test void networkRtpReservesCooldownBeforeSearchingAndPersistsOutcomeBeforeSafeSdkHandoff() throws Exception {
        var search = mock(RegionalTravel.NetworkRtpSearch.class);
        when(search.available()).thenReturn(true);
        var landing = new LogicalLocation("survival", -160.5, 65, 8.5, 0, 0, Dimension.NETHER);
        when(search.find(any(), any())).thenReturn(CompletableFuture.completedFuture(Optional.of(landing)));
        try (var f = new Fixture(0, search)) {
            f.travel.choose(f.player, "RTP", f.choice);
            var submitted = f.submitted.get(10, TimeUnit.SECONDS);
            var operation = UUID.fromString(submitted.metadata().get("operationId"));
            var order = inOrder(f.ledger, search, f.teleports);
            order.verify(f.ledger).begin(eq(f.player.getUniqueId()), eq(operation), eq(f.owner.get().orElseThrow()),
                    eq("RTP"), eq("eu"), eq(f.choice.id()), eq(f.settings.cooldownSeconds()), eq(f.settings.timeoutSeconds()), eq(true));
            order.verify(search).find(f.choice, operation);
            order.verify(f.ledger).submitNetworkRtp(f.player.getUniqueId(), operation, f.owner.get().orElseThrow(),
                    new RegionalSettings.Point("survival", -160.5, 65, 8.5, 0, 0));
            order.verify(f.teleports).requestResolved(f.player.getUniqueId(), submitted);
            assertTrue(submitted.requireSafeBlock());
            assertEquals(landing, submitted.destination());
            f.travel.poll();
            verify(f.ledger, never()).read(any());
        }
    }

    @Test void unavailableNetworkServiceOrCooldownNeverSearchesOrFallsBackToSql() throws Exception {
        for (boolean providerAvailable : List.of(false, true)) {
            var search = mock(RegionalTravel.NetworkRtpSearch.class);
            when(search.available()).thenReturn(providerAvailable);
            try (var f = new Fixture(0, search)) {
                when(f.ledger.begin(any(), any(), any(), anyString(), anyString(), anyString(), anyInt(), anyInt(), eq(true))).thenReturn(false);
                f.travel.choose(f.player, "RTP", f.choice);
                f.writes.submit(f.player.getUniqueId(), () -> null).get(3, TimeUnit.SECONDS);
                assertEquals(0, f.travel.active());
                f.travel.poll();
                verify(search, never()).find(any(), any());
                verify(f.ledger, never()).read(any());
                verify(f.ledger, never()).begin(any(), any(), any(), anyString(), anyString(), anyString(), anyInt(), anyInt());
                verifyNoInteractions(f.teleports);
            }
        }
    }

    @Test void networkRtpRejectsOutOfProfileResultBeforeCountdownAndSubmission() throws Exception {
        var search = mock(RegionalTravel.NetworkRtpSearch.class);
        when(search.available()).thenReturn(true);
        when(search.find(any(), any())).thenReturn(CompletableFuture.completedFuture(Optional.of(new LogicalLocation("survival", 160.5, 65, 8.5, 0, 0))));
        try (var f = new Fixture(1, search)) {
            f.travel.choose(f.player, "RTP", f.choice);
            verify(f.ledger, timeout(3000)).abandonNetworkRtp(eq(f.player.getUniqueId()), any(), any(), eq("REJECTED"));
            assertEquals(0, f.travel.active());
            assertTrue(f.later.isEmpty());
            verifyNoInteractions(f.regions, f.teleports);
        }
    }

    @Test void cancellationDoesNotMutateTheSdkSearchOrLetItsLateResultTouchANewerJourney() throws Exception {
        var search = mock(RegionalTravel.NetworkRtpSearch.class);
        when(search.available()).thenReturn(true);
        var first = new CompletableFuture<Optional<LogicalLocation>>();
        var second = new CompletableFuture<Optional<LogicalLocation>>();
        doReturn(first, second).when(search).find(any(), any());
        try (var f = new Fixture(1, search)) {
            f.travel.choose(f.player, "RTP", f.choice);
            verify(search, timeout(3000)).find(eq(f.choice), any());
            f.travel.onMove(f.player, new Location(f.world, 1, 65, 0));
            assertFalse(first.isDone());
            f.travel.choose(f.player, "RTP", f.choice);
            verify(search, timeout(3000).times(2)).find(eq(f.choice), any());
            first.complete(Optional.of(new LogicalLocation("survival", -160.5, 65, 8.5, 0, 0)));
            assertEquals(1, f.travel.active());
            assertTrue(f.later.isEmpty());
            verify(f.ledger, timeout(3000).times(1)).abandonNetworkRtp(eq(f.player.getUniqueId()), any(), any(), eq("CANCELLED"));
            verifyNoInteractions(f.teleports);
            second.complete(Optional.empty());
        }
    }

    @Test void legacyRtpStillUsesTheSqlJobAndTheSameSafeHandoff() throws Exception {
        try (var f = new Fixture(0)) {
            var point = new RegionalSettings.Point("survival", -160.5, 65, 8.5, 0, 0);
            when(f.ledger.read(any())).thenAnswer(call -> Optional.of(new RegionalLedger.Job(call.getArgument(0),
                    f.player.getUniqueId(), "eu", f.choice.id(), "READY", UUID.randomUUID(), point)));
            f.travel.choose(f.player, "RTP", f.choice);
            f.writes.submit(f.player.getUniqueId(), () -> null).get(3, TimeUnit.SECONDS);
            f.travel.poll();
            assertTrue(f.submitted.get(3, TimeUnit.SECONDS).requireSafeBlock());
            verify(f.ledger).read(any());
            verify(f.ledger, never()).submitNetworkRtp(any(), any(), any(), any());
        }
    }

    @Test void networkTpaUsesLiveTargetDispatchOnceAfterTheMoverCountdownAndDurableSubmission() throws Exception {
        try (var f = new Fixture(1)) {
            var moves = new AtomicInteger();
            var point = new LogicalLocation("survival", 8.5, 65, 8.5, 0, 0, Dimension.NETHER);
            f.travel.networkTpa(f.player, point, "eu", false, () -> true, () -> {
                assertTrue(f.actorOwner.get());
                verify(f.ledger).state(any(), any(), any(), eq("READY"), eq("SUBMITTED"));
                moves.incrementAndGet();
                return f.response;
            });
            f.writes.submit(f.player.getUniqueId(), () -> null).get(3, TimeUnit.SECONDS);
            assertEquals(0, moves.get());
            f.later.getFirst().run();
            f.writes.submit(f.player.getUniqueId(), () -> null).get(3, TimeUnit.SECONDS);
            assertEquals(1, moves.get());
            f.later.getFirst().run();
            assertEquals(1, moves.get());
            verify(f.regions).regionFor(point);
            verifyNoInteractions(f.teleports);
        }
    }
    @Test void repeatedClickCreatesOneOperationAndMovementCancelsCountdown() throws Exception {
        try (var f = new Fixture(1)) {
            f.travel.choose(f.player, "SPAWN", f.choice); f.travel.choose(f.player, "SPAWN", f.choice);
            f.writes.submit(f.player.getUniqueId(), () -> null).get(3, TimeUnit.SECONDS);
            assertEquals(1, f.later.size()); when(f.player.getLocation()).thenReturn(new Location(mock(World.class), 5, 65, 0)); f.later.getFirst().run();
            assertEquals(0, f.travel.active()); verifyNoInteractions(f.teleports);
            verify(f.ledger, times(1)).begin(any(), any(), any(), anyString(), anyString(), anyString(), anyInt(), anyInt());
        }
    }
    @Test void savedHomeIsRecheckedInStorageBeforeSdkSubmission() throws Exception {
        try(var f=new Fixture(0)) {
            f.configs.file(RegionalSettings.FILE).set("features.shared-homes",true);
            f.travel.home(f.player,new RegionalSettings.Point("survival",8.5,65,8.5,0,0),()->false,()->true);
            long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);while(f.travel.active()!=0&&System.nanoTime()<until)Thread.sleep(10);
            assertEquals(0,f.travel.active());verifyNoInteractions(f.teleports);
            verify(f.ledger,never()).state(any(),any(),any(),eq("READY"),eq("SUBMITTED"));
        }
    }
    @Test void savedWarpIsRecheckedBeforeSubmissionAndProviderChangeCancelsCountdown() throws Exception {
        for(boolean changedDuringCountdown:List.of(false,true))try(var f=new Fixture(changedDuringCountdown?1:0)) {
            f.configs.file(RegionalSettings.FILE).set("features.shared-warps",true);var selected=new java.util.concurrent.atomic.AtomicBoolean(true);var checked=new java.util.concurrent.atomic.AtomicBoolean();
            f.travel.warp(f.player,new RegionalSettings.Point("survival",8.5,65,8.5,0,0),selected::get,(player,op,authority)->{checked.set(true);return changedDuringCountdown;});
            long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);
            if(changedDuringCountdown){while(f.later.isEmpty()&&System.nanoTime()<until)Thread.sleep(10);assertFalse(f.later.isEmpty());selected.set(false);f.later.getFirst().run();}
            else while(f.travel.active()!=0&&System.nanoTime()<until)Thread.sleep(10);
            assertEquals(!changedDuringCountdown,checked.get());assertEquals(0,f.travel.active());verifyNoInteractions(f.teleports);verify(f.ledger,never()).state(any(),any(),any(),eq("READY"),eq("SUBMITTED"));
        }
    }
    @Test void editingAHomeDuringCountdownCancelsTheCapturedDestination() throws Exception {
        try(var f=new Fixture(1)) {
            f.configs.file(RegionalSettings.FILE).set("features.shared-homes",true);var unchanged=new java.util.concurrent.atomic.AtomicBoolean(true);
            f.travel.home(f.player,new RegionalSettings.Point("survival",8.5,65,8.5,0,0),()->true,unchanged::get);
            long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);while(f.later.isEmpty()&&System.nanoTime()<until)Thread.sleep(10);
            assertFalse(f.later.isEmpty());unchanged.set(false);f.later.getFirst().run();assertEquals(0,f.travel.active());verifyNoInteractions(f.teleports);
        }
    }
    @Test void permissionOrConfigurationRevocationDuringCountdownPreventsSubmission() throws Exception {
        for (boolean revision : List.of(true, false)) try (var f = new Fixture(1)) {
            f.travel.choose(f.player, "SPAWN", f.choice); f.writes.submit(f.player.getUniqueId(), () -> null).get(3, TimeUnit.SECONDS);
            if (revision) when(f.configs.revision()).thenReturn(1L); else when(f.player.hasPermission("essentialsdx.command.spawn")).thenReturn(false);
            f.later.getFirst().run(); verifyNoInteractions(f.teleports); assertEquals(0, f.travel.active());
        }
    }

    @Test void localUtilityTravelUsesSdkSafetyAndRejectsAnotherWorkerInTheSameRegion() throws Exception {
        for (boolean sameWorker : List.of(true, false)) try (var f = new Fixture(0)) {
            f.mapWorld();
            if (!sameWorker) when(f.regions.serverFor(any())).thenReturn(CompletableFuture.completedFuture(
                    Optional.of(new RegionalServer("eu-other", "eu", "proxy", "Proxy", RegionalServer.Status.ONLINE, 1, 50))));
            f.travel.moveLocal(f.player, "top", new Location(f.world, 0.5, 80, 0.5));
            if (sameWorker) {
                var request = f.submitted.get(3, TimeUnit.SECONDS);
                assertTrue(request.requireSafeBlock());
                assertEquals("ESSENTIALSDX_TOP", request.cause());
                assertEquals(new LogicalLocation("survival", 0.5, 80, 0.5, 0, 0), request.destination());
            } else {
                verify(f.messages, timeout(3000)).sendRaw(eq(f.player), contains("this worker"));
                verifyNoInteractions(f.teleports);
            }
            verify(f.player, never()).teleport(any(Location.class));
        }
    }

    @Test void caseVisitWaitsForFinalReviewAndClosesOnlyAfterActualArrival() throws Exception {
        try (var f = new Fixture(5)) {
            var point = new LogicalLocation("survival", 10, 65, 10, 0, 0);
            var review = new CompletableFuture<Boolean>();
            var reviewing = new CountDownLatch(1);
            var completion = f.travel.caseVisit(f.player, point, () -> true, () -> {
                reviewing.countDown();
                return review;
            });
            assertTrue(reviewing.await(3, TimeUnit.SECONDS));
            assertFalse(f.submitted.isDone());
            assertFalse(completion.isDone());
            review.complete(true);
            var sent = f.submitted.get(3, TimeUnit.SECONDS);
            assertEquals("ESSENTIALSDX_CASE_VISIT", sent.cause());
            assertTrue(sent.requireSafeBlock());
            assertEquals(point, sent.destination());
            assertFalse(completion.isDone());
            f.response.complete(new TeleportResult(TeleportResult.Status.LOCAL_COMPLETED, Optional.empty(), "LOCAL_COMPLETED", ""));
            assertTrue(completion.get(3, TimeUnit.SECONDS));
            assertTrue(f.finalized.isDone());
        }
    }

    @Test void caseVisitFailsClosedWhenTheSubjectChangesAtFinalReview() throws Exception {
        try (var f = new Fixture(0)) {
            var point = new LogicalLocation("survival", 10, 65, 10, 0, 0);
            var completion = f.travel.caseVisit(f.player, point, () -> true, () -> CompletableFuture.completedFuture(false));
            assertFalse(completion.get(3, TimeUnit.SECONDS));
            assertFalse(f.submitted.isDone());
            verify(f.ledger, timeout(3000)).state(any(), any(), any(), eq("SUBMITTED"), eq("REJECTED"));
        }
    }

    @Test void backRecordsOnlyACompletedLocalJourneyAndRemembersTheExactDeparture() throws Exception {
        try (var f = new Fixture(0)) {
            f.returnTerrain();
            var origin = new Location(f.world, 8.25, 65, 10.5, 17, -6);
            when(f.player.getLocation()).thenReturn(origin);
            f.travel.back(f.player);
            verify(f.messages).sendRaw(eq(f.player), contains("No return point is available"));
            verifyNoInteractions(f.teleports);
            var destination = new Location(f.world, 17.5, 65, 19.5);
            f.travel.moveLocal(f.player, "jump", destination);
            f.submitted.get(3, TimeUnit.SECONDS);
            when(f.player.getLocation()).thenReturn(destination);
            f.response.complete(new TeleportResult(TeleportResult.Status.LOCAL_COMPLETED, Optional.empty(), "COMPLETED", ""));
            verify(f.messages, timeout(3000)).sound(f.player, "teleport-complete", .6f, 1.1f);

            var sent = new CompletableFuture<ResolvedTeleport>();
            var rejected = new CompletableFuture<TeleportResult>();
            doAnswer(call -> { sent.complete(call.getArgument(1)); return rejected; }).when(f.teleports).requestResolved(any(), any());
            f.travel.back(f.player);
            var back = sent.get(3, TimeUnit.SECONDS);
            assertEquals("ESSENTIALSDX_BACK", back.cause());
            assertEquals(new LogicalLocation("survival", origin.getX(), origin.getY(), origin.getZ(), origin.getYaw(), origin.getPitch()),
                    back.destination());
            assertTrue(back.requireSafeBlock());
            rejected.complete(new TeleportResult(TeleportResult.Status.REJECTED, Optional.empty(), "UNSAFE", ""));
            verify(f.messages, timeout(3000)).sendRaw(eq(f.player), contains("Travel could not complete safely"));

            var retry = new CompletableFuture<ResolvedTeleport>();
            doAnswer(call -> { retry.complete(call.getArgument(1)); return new CompletableFuture<TeleportResult>(); })
                    .when(f.teleports).requestResolved(any(), any());
            f.travel.back(f.player);
            assertEquals(back.destination(), retry.get(3, TimeUnit.SECONDS).destination());
        }
    }

    @Test void backHistoryCannotBeReusedAfterHandoffOrAuthorityReplacement() throws Exception {
        for (boolean handoff : List.of(true, false)) try (var f = new Fixture(0)) {
            f.returnTerrain();
            when(f.player.getLocation()).thenReturn(new Location(f.world, 8.5, 65, 8.5));
            f.travel.choose(f.player, "SPAWN", f.choice);
            f.submitted.get(3, TimeUnit.SECONDS);
            if (handoff) {
                f.response.complete(new TeleportResult(TeleportResult.Status.TRANSFER_STARTED,
                        Optional.of(UUID.randomUUID()), "TRANSFER_STARTED", ""));
                verify(f.messages, timeout(3000)).sendRaw(eq(f.player), contains("transfer is starting"));
            } else {
                when(f.player.getLocation()).thenReturn(new Location(f.world, 17.5, 65, 19.5));
                f.response.complete(new TeleportResult(TeleportResult.Status.LOCAL_COMPLETED, Optional.empty(), "COMPLETED", ""));
                verify(f.messages, timeout(3000)).sound(f.player, "teleport-complete", .6f, 1.1f);
                f.owner.set(Optional.of(new FencedPlayerWrite(UUID.randomUUID(), f.settings.serverId(), "eu", 2, 0)));
            }
            f.travel.back(f.player);
            verify(f.messages).sendRaw(eq(f.player), contains("No return point is available"));
            verify(f.teleports, times(1)).requestResolved(any(), any());
        }
    }

    @Test void guardedTpaNeverCallsTheSdkUntilTheFinalRecipientReviewSucceeds() throws Exception {
        for (boolean accepted : List.of(true, false)) try (var f = new Fixture(0)) {
            var review = new CompletableFuture<Boolean>();
            var entered = new CompletableFuture<Void>();
            f.travel.guardedTpa(f.player, new RegionalSettings.Point("survival", 8.5, 65, 8.5, 0, 0),
                    "eu", () -> true, () -> {
                        entered.complete(null);
                        return review;
                    });
            entered.get(3, TimeUnit.SECONDS);
            verify(f.ledger).state(any(), any(), any(), eq("READY"), eq("SUBMITTED"));
            verifyNoInteractions(f.teleports);
            review.complete(accepted);
            if (accepted) {
                var resolved = f.submitted.get(3, TimeUnit.SECONDS);
                assertEquals("ESSENTIALSDX_TPA", resolved.cause());
                assertNotNull(resolved.metadata().get("operationId"));
                assertTrue(resolved.requireSafeBlock());
            } else {
                verify(f.ledger, timeout(3000)).state(any(), any(), any(), eq("SUBMITTED"), eq("REJECTED"));
                verifyNoInteractions(f.teleports);
            }
        }
    }

    @Test void hubHonorsItsCountdownAndManagedServerAliasUsesNativeSafeTravel() throws Exception {
        for (boolean hub : List.of(true, false)) try (var f = new Fixture(0)) {
            if (hub) {
                f.configs.file(RegionalHubCommands.CONFIG).set("teleport.delay-seconds", 1);
                f.configs.file(RegionalHubCommands.CONFIG).set("teleport.countdown-display", "CHAT");
                f.travel.savedSpawn(f.player, "HUB", f.choice, f.choice.spawn(), () -> true, (player, op, lease) -> true);
                f.writes.submit(f.player.getUniqueId(), () -> null).get(3, TimeUnit.SECONDS);
                verify(f.messages).sendRaw(eq(f.player), contains("Teleporting"), eq(Map.of("seconds", 1)));
                verifyNoInteractions(f.teleports);
                f.later.getFirst().run();
            } else {
                f.travel.savedSpawn(f.player, "SERVER", f.choice, f.choice.spawn(), () -> true, (player, op, lease) -> true);
            }
            var request = f.submitted.get(3, TimeUnit.SECONDS);
            assertEquals(hub ? "ESSENTIALSDX_HUB" : "ESSENTIALSDX_SERVER", request.cause());
            assertEquals(RegionalTravel.logical(f.choice.spawn()), request.destination());
            assertTrue(request.requireSafeBlock());
            verify(f.player, never()).sendPluginMessage(any(), anyString(), any());
        }
    }

    @Test void hubWarpRevisionRefusalNeverCallsNativeTravel() throws Exception {
        try (var f = new Fixture(0)) {
            var submitted = new AtomicBoolean();
            f.travel.hubWarp(f.player, f.choice.spawn(), () -> true, (player, operation, fence) -> {
                submitted.set(true);
                return false;
            });
            verify(f.messages, timeout(3000)).sendRaw(eq(f.player), contains("hub destination changed"));
            assertTrue(submitted.get());
            verifyNoInteractions(f.teleports);
        }
    }

    @Test void savedSpawnRoutesKeepTheirCommandCauseAndVerifyTheReviewedPointExactlyOnce() throws Exception {
        for (String kind : List.of("SPAWN", "FIRSTSPAWN", "HUB", "SERVER")) try (var f = new Fixture(0, null, "server.spawn.eu")) {
            var admission = mock(RegionalTravel.SavedSubmission.class);
            when(admission.submit(any(), any(), any())).thenReturn(true);
            var reviewed = new RegionalSettings.Point(f.choice.world(), 48.5, 72, -7.25, 90, 15);
            f.travel.savedSpawn(f.player, kind, f.choice, reviewed, () -> true, admission);

            var request = f.submitted.get(3, TimeUnit.SECONDS);
            UUID operation = UUID.fromString(request.metadata().get("operationId"));
            UUID player = f.player.getUniqueId();
            var authority = f.owner.get().orElseThrow();
            var order = inOrder(f.ledger, admission, f.teleports);
            order.verify(f.ledger).begin(player, operation, authority, kind, f.choice.region(), f.choice.id(),
                    f.settings.cooldownSeconds(), f.settings.timeoutSeconds());
            order.verify(admission).submit(player, operation, authority);
            order.verify(f.teleports).requestResolved(player, request);
            verifyNoMoreInteractions(admission);
            verify(f.ledger, never()).state(any(), any(), any(), eq("READY"), eq("SUBMITTED"));
            verify(f.player, atLeastOnce()).hasPermission("essentialsdx.command." + kind.toLowerCase(Locale.ROOT));
            assertEquals("ESSENTIALSDX_" + kind, request.cause());
            assertEquals(RegionalTravel.logical(reviewed), request.destination());
            assertTrue(request.requireSafeBlock());
        }
    }

    @Test void firstSpawnHonorsItsOwnCommandAndCardPermissionsAndRefusesAnotherWorld() throws Exception {
        try (var f = new Fixture(0, null, "server.spawn.eu")) {
            var admission = mock(RegionalTravel.SavedSubmission.class);
            var point = f.choice.spawn();
            when(f.player.hasPermission("essentialsdx.command.firstspawn")).thenReturn(false);
            f.travel.savedSpawn(f.player, "FIRSTSPAWN", f.choice, point, () -> true, admission);
            when(f.player.hasPermission("essentialsdx.command.firstspawn")).thenReturn(true);
            when(f.player.hasPermission("server.spawn.eu")).thenReturn(false);
            f.travel.savedSpawn(f.player, "FIRSTSPAWN", f.choice, point, () -> true, admission);
            when(f.player.hasPermission("server.spawn.eu")).thenReturn(true);
            f.configs.file("modules/spawn/config.yml").set("commands.firstspawn", false);
            f.travel.savedSpawn(f.player, "FIRSTSPAWN", f.choice, point, () -> true, admission);
            f.configs.file("modules/spawn/config.yml").set("commands.firstspawn", true);
            f.travel.savedSpawn(f.player, "FIRSTSPAWN", f.choice,
                    new RegionalSettings.Point("nether", point.x(), point.y(), point.z(), point.yaw(), point.pitch()), () -> true, admission);
            verifyNoInteractions(f.ledger, admission, f.regions, f.teleports);
        }
    }

    @Test void spawnRevisionChangeAfterCountdownKeepsThePlayerOnTheSource() throws Exception {
        try (var f = new Fixture(0)) {
            f.configs.file("modules/spawn/config.yml").set("teleport.delay-seconds", 1);
            f.configs.file("modules/spawn/config.yml").set("teleport.countdown-display", "NONE");
            var admission = mock(RegionalTravel.SavedSubmission.class);
            f.travel.savedSpawn(f.player, "SPAWN", f.choice, f.choice.spawn(), () -> true, admission);
            f.writes.submit(f.player.getUniqueId(), () -> null).get(3, TimeUnit.SECONDS);
            assertEquals(1, f.later.size());
            verifyNoInteractions(admission, f.teleports);
            f.later.getFirst().run();
            verify(f.messages, timeout(3000)).sendRaw(eq(f.player), contains("spawn destination changed"));
            verify(admission, times(1)).submit(eq(f.player.getUniqueId()), any(), eq(f.owner.get().orElseThrow()));
            verifyNoInteractions(f.teleports);
        }
    }

    @Test void rejectedSpawnAfterCommittedAdmissionUpdatesReceiptOnlyUnderTheOriginalFence() throws Exception {
        for (boolean sameAuthority : List.of(true, false)) try (var f = new Fixture(0)) {
            var ownerGuard = new AtomicBoolean(true);
            var admitted = new AtomicReference<UUID>();
            var authority = f.owner.get().orElseThrow();
            f.travel.savedSpawn(f.player, "FIRSTSPAWN", f.choice, f.choice.spawn(), ownerGuard::get,
                    (player, operation, fence) -> {
                        admitted.set(operation);
                        ownerGuard.set(false);
                        if (!sameAuthority) f.owner.set(Optional.empty());
                        return true;
                    });
            verify(f.messages, timeout(3000)).sendRaw(eq(f.player), contains("Journey cancelled"));
            if (sameAuthority) {
                verify(f.ledger, timeout(3000)).state(f.player.getUniqueId(), admitted.get(), authority, "SUBMITTED", "REJECTED");
            } else {
                f.writes.submit(f.player.getUniqueId(), () -> null).get(3, TimeUnit.SECONDS);
                verify(f.ledger, never()).state(any(), any(), any(), eq("SUBMITTED"), eq("REJECTED"));
            }
            verifyNoInteractions(f.teleports);
        }
    }
}
