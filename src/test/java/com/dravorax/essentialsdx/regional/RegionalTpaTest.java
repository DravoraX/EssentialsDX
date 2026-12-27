package com.dravorax.essentialsdx.regional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import com.dravora.multiregion.api.*;
import com.dravora.multiregion.api.model.*;
import com.dravora.multiregion.api.player.*;
import com.dravora.multiregion.api.region.RegionService;
import com.dravorax.essentialsdx.command.CommandContext;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import com.dravorax.essentialsdx.settings.PlayerPreferences;
import com.dravorax.essentialsdx.settings.Preference;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

class RegionalTpaTest {
    private static final class Fixture {
        final DravoraMultiRegionApi api = mock(DravoraMultiRegionApi.class); final RegionService regions = mock(RegionService.class);
        final PlayerAuthorityService authority = mock(PlayerAuthorityService.class); final RegionalTravel travel = mock(RegionalTravel.class);
        final PlatformScheduler scheduler = mock(PlatformScheduler.class); final MessageService messages = mock(MessageService.class);
        final ConfigurationManager configs = mock(ConfigurationManager.class); final Player sender = player("Alice"), target = player("Bob");
        final World world = mock(World.class);
        final YamlConfiguration module = new YamlConfiguration();
        final AtomicLong clock = new AtomicLong(TimeUnit.SECONDS.toNanos(100)); final RegionalTpa tpa;
        final PlayerWriteQueue writes = mock(PlayerWriteQueue.class);
        Fixture() throws Exception {
            var file = RegionalSettingsTest.defaults(); file.set("enabled", true); module.set("enabled", true);
            when(configs.file(anyString())).thenReturn(module); when(configs.file(RegionalSettings.FILE)).thenReturn(file);
            when(api.regions()).thenReturn(regions); when(api.authority()).thenReturn(authority);
            when(authority.currentWrite(sender.getUniqueId())).thenReturn(Optional.of(new FencedPlayerWrite(UUID.randomUUID(), "eu-survival", "eu", 1, 0)));
            when(authority.currentWrite(target.getUniqueId())).thenReturn(Optional.of(new FencedPlayerWrite(UUID.randomUUID(), "eu-survival", "eu", 2, 0)));
            when(regions.cachedRegion("eu")).thenReturn(Optional.of(new Region("eu", "Europe", "survival", RegionStatus.ONLINE, 1, 1)));
            doAnswer(call -> { ((Runnable)call.getArgument(1)).run(); return null; }).when(scheduler).runEntity(any(), any(), any());
            when(world.getName()).thenReturn("world"); when(sender.getLocation()).thenReturn(new Location(world, 8.5, 65, 8.5)); when(target.getLocation()).thenReturn(new Location(world, 88.5, 65, 8.5));
            when(writes.submit(any(), any())).thenAnswer(call -> {
                try { return CompletableFuture.completedFuture(call.<java.util.function.Supplier<?>>getArgument(1).get()); }
                catch (RuntimeException error) { return CompletableFuture.failedFuture(error); }
            });
            tpa = new RegionalTpa(api, RegionalSettings.parse(file), scheduler, messages, configs, travel, writes, clock::get);
        }
        void automatic(String choice) {
            assertTrue(tpa.automatic(new CommandContext(target, "tpaauto", new String[]{choice}, messages)));
        }
        org.mockito.MockedStatic<Bukkit> directory() {
            var bukkit = mockStatic(Bukkit.class);
            bukkit.when(() -> Bukkit.getPlayerExact("Bob")).thenReturn(target);
            bukkit.when(() -> Bukkit.getPlayer(sender.getUniqueId())).thenReturn(sender);
            return bukkit;
        }
        static Player player(String name) { var p = mock(Player.class); when(p.getUniqueId()).thenReturn(UUID.randomUUID()); when(p.getName()).thenReturn(name); when(p.isOnline()).thenReturn(true); when(p.hasPermission(anyString())).thenReturn(true); when(p.canSee(any(Player.class))).thenReturn(true); return p; }
    }
    @Test void bothMessagesCarryLiteralAuthoritativeRegionLabelsAndConsentIsSingleUse() throws Exception {
        var f = new Fixture();
        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(() -> Bukkit.getPlayerExact("Bob")).thenReturn(f.target); bukkit.when(() -> Bukkit.getPlayer(f.sender.getUniqueId())).thenReturn(f.sender);
            f.tpa.request(f.sender, "Bob", false);
            verify(f.messages).sendRaw(eq(f.sender), anyString(), argThat(values -> values.get("player").equals("Bob") && values.get("region").equals("Europe")));
            verify(f.messages).sendRaw(eq(f.target), anyString(), argThat(values -> values.get("player").equals("Alice") && values.get("region").equals("Europe")));
            f.tpa.respond(f.target, "Alice", true); f.tpa.respond(f.target, "Alice", true);
            verify(f.travel, times(1)).tpa(eq(f.sender), argThat(point -> point.x()==88.5 && point.worldId().equals("survival")), eq("eu"), eq(false), any(java.util.function.BooleanSupplier.class));
        }
    }
    @Test void expirationDisconnectAndRevokedAcceptanceCannotTeleport() throws Exception {
        for (int scenario = 0; scenario < 3; scenario++) {
            var f = new Fixture(); try (var bukkit = mockStatic(Bukkit.class)) {
                bukkit.when(() -> Bukkit.getPlayerExact("Bob")).thenReturn(f.target); bukkit.when(() -> Bukkit.getPlayer(f.sender.getUniqueId())).thenReturn(f.sender);
                f.tpa.request(f.sender, "Bob", false);
                if (scenario==0) { f.clock.addAndGet(TimeUnit.SECONDS.toNanos(61)); f.tpa.expire(); }
                if (scenario==1) f.tpa.remove(f.sender.getUniqueId());
                if (scenario==2) when(f.target.hasPermission("essentialsdx.command.tpa")).thenReturn(false);
                f.tpa.respond(f.target, "Alice", true); verify(f.travel, never()).tpa(any(), any(), anyString(), anyBoolean(), any(java.util.function.BooleanSupplier.class));
            }
        }
    }
    @Test void crossBackendNameAndUnknownAuthorityFailClosedWithoutSendingRemoteCommands() throws Exception {
        var f = new Fixture(); try (var bukkit = mockStatic(Bukkit.class)) {
            f.tpa.request(f.sender, "Remote", false); verifyNoInteractions(f.regions);
            bukkit.when(() -> Bukkit.getPlayerExact("Bob")).thenReturn(f.target); when(f.authority.currentWrite(f.sender.getUniqueId())).thenReturn(Optional.empty());
            f.tpa.request(f.sender, "Bob", false); verify(f.messages, never()).sendRaw(eq(f.target), anyString(), anyMap());
            verify(f.travel, never()).tpa(any(), any(), anyString(), anyBoolean(), any(java.util.function.BooleanSupplier.class));
        }
    }
    @Test void hereDirectionMovesTheConsentingRecipientToRequesterAndSpamIsBounded() throws Exception {
        var f = new Fixture(); try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(() -> Bukkit.getPlayerExact("Bob")).thenReturn(f.target); bukkit.when(() -> Bukkit.getPlayer(f.sender.getUniqueId())).thenReturn(f.sender);
            f.tpa.request(f.sender, "Bob", true); f.tpa.request(f.sender, "Bob", true); f.tpa.respond(f.target, "Alice", true);
            verify(f.travel, times(1)).tpa(eq(f.target), argThat(point -> point.x()==8.5), eq("eu"), eq(true), any(java.util.function.BooleanSupplier.class));
            verify(f.regions, never()).playerRegion(any());
        }
    }
    @Test void delayedRequestCannotAppearAfterSourceAuthorityFreezes() throws Exception {
        var f = new Fixture(); var waiting = new CompletableFuture<Object>(); var operation = new AtomicReference<java.util.function.Supplier<?>>();
        when(f.writes.submit(any(), any())).thenAnswer(call -> { operation.set(call.getArgument(1)); return waiting; });
        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(() -> Bukkit.getPlayerExact("Bob")).thenReturn(f.target); f.tpa.request(f.sender,"Bob",false);
            when(f.authority.currentWrite(f.sender.getUniqueId())).thenReturn(Optional.empty()); waiting.complete(operation.get().get());
            verify(f.messages, never()).sendRaw(eq(f.target),anyString(),anyMap()); verify(f.travel, never()).tpa(any(),any(),anyString(),anyBoolean(),any(java.util.function.BooleanSupplier.class));
        }
    }
    @Test void cancellingAnOutgoingRequestDuringAdmissionKeepsItCancelled() throws Exception {
        var f = new Fixture();
        var waiting = new CompletableFuture<Object>();
        var operation = new AtomicReference<java.util.function.Supplier<?>>();
        when(f.writes.submit(any(), any())).thenAnswer(call -> {
            operation.set(call.getArgument(1));
            return waiting;
        });
        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(() -> Bukkit.getPlayerExact("Bob")).thenReturn(f.target);
            bukkit.when(() -> Bukkit.getPlayer(f.sender.getUniqueId())).thenReturn(f.sender);
            f.tpa.request(f.sender, "Bob", false);
            f.tpa.remove(f.sender.getUniqueId());
            waiting.complete(operation.get().get());
            f.tpa.respond(f.target, "Alice", true);
            verify(f.messages, never()).sendRaw(any(), anyString(), anyMap());
            verify(f.travel, never()).tpa(any(), any(), anyString(), anyBoolean(), any(java.util.function.BooleanSupplier.class));
        }
    }
    @Test void acceptanceWaitsForRecipientValidation() throws Exception {
        var f = new Fixture();
        var delivery = new AtomicReference<Runnable>();
        doAnswer(call -> {
            delivery.set(call.getArgument(1));
            return null;
        }).when(f.scheduler).runEntity(eq(f.target), any(), any());
        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(() -> Bukkit.getPlayerExact("Bob")).thenReturn(f.target);
            bukkit.when(() -> Bukkit.getPlayer(f.sender.getUniqueId())).thenReturn(f.sender);
            f.tpa.request(f.sender, "Bob", false);
            f.tpa.respond(f.target, "Alice", true);
            verify(f.travel, never()).tpa(any(), any(), anyString(), anyBoolean(), any(java.util.function.BooleanSupplier.class));
            delivery.get().run();
            f.tpa.respond(f.target, "Alice", true);
            verify(f.travel, times(1)).tpa(eq(f.sender), any(), eq("eu"), eq(false), any(java.util.function.BooleanSupplier.class));
        }
    }
    @Test void missingCachedLabelOrRemoteTargetAuthorityRefusesWithoutDirectoryCalls() throws Exception {
        for(boolean remote:List.of(false,true)) {
            var f=new Fixture();try(var bukkit=mockStatic(Bukkit.class)) {
                bukkit.when(()->Bukkit.getPlayerExact("Bob")).thenReturn(f.target);
                if(remote)when(f.authority.currentWrite(f.target.getUniqueId())).thenReturn(Optional.of(new FencedPlayerWrite(UUID.randomUUID(),"sa-worker","sa",2,0)));
                else when(f.regions.cachedRegion("eu")).thenReturn(Optional.empty());
                f.tpa.request(f.sender,"Bob",false);
                verify(f.messages,never()).sendRaw(eq(f.target),anyString(),anyMap());verify(f.regions,never()).playerRegion(any());verify(f.travel,never()).tpa(any(),any(),anyString(),anyBoolean(),any(java.util.function.BooleanSupplier.class));
            }
        }
    }

    @Test void optedInRecipientAutomaticallyAcceptsOneExactNormalInvitation() throws Exception {
        var f = new Fixture();
        try (var bukkit = f.directory()) {
            f.automatic("on");
            verify(f.messages).send(f.target, "tpa.auto-enabled");
            f.tpa.request(f.sender, "Bob", false);
            f.tpa.respond(f.target, "Alice", true);
            verify(f.travel).guardedTpa(eq(f.sender), argThat(point -> point.x() == 88.5), eq("eu"), any(), any());
            verify(f.travel, never()).tpa(any(), any(), anyString(), anyBoolean(), any());
            verify(f.messages, never()).sendRaw(eq(f.target), anyString(), anyMap());
        }
    }

    @Test void hereInvitationAlwaysWaitsForManualConsent() throws Exception {
        var f = new Fixture();
        try (var bukkit = f.directory()) {
            f.automatic("on");
            f.tpa.request(f.sender, "Bob", true);
            verify(f.messages).sendRaw(eq(f.target), anyString(), anyMap());
            verify(f.travel, never()).guardedTpa(any(), any(), anyString(), any(), any());
            verify(f.travel, never()).tpa(any(), any(), anyString(), anyBoolean(), any());
            f.tpa.respond(f.target, "Alice", true);
            verify(f.travel).tpa(eq(f.target), any(), eq("eu"), eq(true), any());
        }
    }

    @Test void offThenOnDoesNotAutomaticallyAcceptAnOlderInvitation() throws Exception {
        var f = new Fixture();
        try (var bukkit = f.directory()) {
            f.automatic("on");
            var queued = new AtomicReference<Runnable>();
            doAnswer(call -> { queued.set(call.getArgument(1)); return null; })
                    .doAnswer(call -> { call.<Runnable>getArgument(1).run(); return null; })
                    .when(f.scheduler).runEntity(eq(f.target), any(), any());
            f.tpa.request(f.sender, "Bob", false);
            f.automatic("off");
            f.automatic("on");
            queued.get().run();
            verify(f.travel, never()).guardedTpa(any(), any(), anyString(), any(), any());
            verify(f.messages).sendRaw(eq(f.target), anyString(), anyMap());
            f.tpa.respond(f.target, "Alice", true);
            verify(f.travel).tpa(eq(f.sender), any(), eq("eu"), eq(false), any());
        }
    }

    @Test void manuallyAcceptedInvitationCannotAdoptEitherPlayersReplacementAuthority() throws Exception {
        for (boolean replaceSender : List.of(true, false)) {
            var f = new Fixture();
            try (var bukkit = f.directory()) {
                f.tpa.request(f.sender, "Bob", false);
                UUID replaced = (replaceSender ? f.sender : f.target).getUniqueId();
                when(f.authority.currentWrite(replaced)).thenReturn(
                        Optional.of(new FencedPlayerWrite(UUID.randomUUID(), "eu-survival", "eu", 3, 0)));
                f.tpa.respond(f.target, "Alice", true);
                verify(f.travel, never()).tpa(any(), any(), anyString(), anyBoolean(), any());
            }
        }
    }

    @Test void automaticFinalReviewHonorsPermissionsPrivacyAndRetirement() throws Exception {
        var f = new Fixture();
        var preferences = mock(PlayerPreferences.class);
        when(f.messages.preferences()).thenReturn(preferences);
        when(preferences.allows(f.target.getUniqueId(), Preference.REQUESTS)).thenReturn(true);
        var moverGuard = new AtomicReference<BooleanSupplier>();
        var recipientReview = new AtomicReference<Supplier<CompletionStage<Boolean>>>();
        doAnswer(call -> { moverGuard.set(call.getArgument(3)); recipientReview.set(call.getArgument(4)); return null; })
                .when(f.travel).guardedTpa(any(), any(), anyString(), any(), any());
        try (var bukkit = f.directory()) {
            f.automatic("on");
            f.tpa.request(f.sender, "Bob", false);
            assertTrue(moverGuard.get().getAsBoolean());
            assertTrue(recipientReview.get().get().toCompletableFuture().join());

            when(f.target.hasPermission("essentialsdx.command.tpaauto")).thenReturn(false);
            assertFalse(recipientReview.get().get().toCompletableFuture().join());
            when(f.target.hasPermission("essentialsdx.command.tpaauto")).thenReturn(true);
            when(preferences.allows(f.target.getUniqueId(), Preference.REQUESTS)).thenReturn(false);
            assertFalse(moverGuard.get().getAsBoolean());
            assertFalse(recipientReview.get().get().toCompletableFuture().join());
            when(preferences.allows(f.target.getUniqueId(), Preference.REQUESTS)).thenReturn(true);
            f.tpa.retire(f.target.getUniqueId());
            assertFalse(moverGuard.get().getAsBoolean());
            f.automatic("status");
            verify(f.messages).send(f.target, "tpa.auto-disabled");
        }
    }
}
