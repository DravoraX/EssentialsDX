package com.dravorax.essentialsdx.command;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import com.dravorax.essentialsdx.user.UserStateService;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

class SpectateRegressionTest {
    @Test void offAndNoArgumentsAreSafeAndDoNotChangeAnUnrelatedMode() {
        var player=mock(Player.class);when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        var currentMode = new AtomicReference<GameMode>();
        when(player.getGameMode()).thenAnswer(ignored -> currentMode.get());
        doAnswer(call -> { currentMode.set(call.getArgument(0)); return null; }).when(player).setGameMode(any());
        var messages=mock(MessageService.class);
        var commands=new StaffCommands(new UserStateService(),mock(ConfigurationManager.class),mock(PlatformScheduler.class),messages);
        for(var mode:GameMode.values()) {
            for(String[] args:new String[][]{new String[0],new String[]{"off"}}) {
                currentMode.set(mode);
                clearInvocations(player);
                commands.spectate(new CommandContext(player,"spectate",args,messages));
                if(mode==GameMode.SPECTATOR) { verify(player).setSpectatorTarget(null);verify(player).setGameMode(GameMode.SURVIVAL); }
                else { verify(player,never()).setSpectatorTarget(any());verify(player,never()).setGameMode(any()); }
            }
        }
    }
    @Test void switchingTargetsRestoresOriginalModeAndQuitDiscardsTheSession() {
        var users=new UserStateService();var player=mock(Player.class);var target=mock(Player.class);
        var id=UUID.randomUUID();when(player.getUniqueId()).thenReturn(id);when(target.getName()).thenReturn("Target");
        var mode=new AtomicReference<>(GameMode.CREATIVE);when(player.getGameMode()).thenAnswer(c->mode.get());
        doAnswer(c->{mode.set(c.getArgument(0));return null;}).when(player).setGameMode(any());
        mockCamera(player);
        when(player.canSee(target)).thenReturn(true);
        var messages=mock(MessageService.class);
        var commands=new StaffCommands(users,mock(ConfigurationManager.class),mock(PlatformScheduler.class),messages);
        try(var bukkit=mockStatic(Bukkit.class)) {
            bukkit.when(()->Bukkit.getPlayerExact("Target")).thenReturn(target);
            commands.spectate(new CommandContext(player,"spectate",new String[]{"Target"},messages));
            commands.spectate(new CommandContext(player,"spectate",new String[]{"Target"},messages));
            commands.spectate(new CommandContext(player,"spectate",new String[]{"off"},messages));
            assertEquals(GameMode.CREATIVE,mode.get());
            users.beginSpectating(id,GameMode.ADVENTURE);users.removeEphemeral(id);assertTrue(users.finishSpectating(id).isEmpty());
        }
    }
    @Test void foliaStillRejectsCrossEntityAttachmentWithoutChangingMode() {
        var player=mock(Player.class);var target=mock(Player.class);var scheduler=mock(PlatformScheduler.class);when(scheduler.isFolia()).thenReturn(true);
        var messages=mock(MessageService.class);var commands=new StaffCommands(new UserStateService(),mock(ConfigurationManager.class),scheduler,messages);
        when(player.canSee(target)).thenReturn(true);
        try(var bukkit=mockStatic(Bukkit.class)) {
            bukkit.when(()->Bukkit.getPlayerExact("Target")).thenReturn(target);
            commands.spectate(new CommandContext(player,"spectate",new String[]{"Target"},messages));
            verify(player,never()).setGameMode(any());verify(player,never()).setSpectatorTarget(any());verify(messages).send(player,"error.folia-cross-entity");
        }
    }
    @Test void keepsTheCreativeOriginWhenTheCameraOrModeResetIsVetoed() {
        var users = new UserStateService();
        var messages = mock(MessageService.class);
        var viewer = mock(Player.class);
        var target = mock(Player.class);
        UUID id = UUID.randomUUID();
        when(viewer.getUniqueId()).thenReturn(id);
        when(viewer.getGameMode()).thenReturn(GameMode.SPECTATOR);
        when(viewer.getSpectatorTarget()).thenReturn(target);
        users.beginSpectating(id, GameMode.CREATIVE);
        var commands = new StaffCommands(users, mock(ConfigurationManager.class), mock(PlatformScheduler.class), messages);
        var off = new CommandContext(viewer, "spectate", new String[]{"off"}, messages);

        commands.spectate(off);
        verify(viewer, never()).setGameMode(any());
        assertEquals(GameMode.CREATIVE, users.spectatorOrigin(id).orElseThrow());
        when(viewer.getSpectatorTarget()).thenReturn(null);
        commands.spectate(off);
        verify(viewer).setGameMode(GameMode.CREATIVE);
        assertEquals(GameMode.CREATIVE, users.spectatorOrigin(id).orElseThrow());
        verify(messages, times(2)).send(viewer, "staff.spectate-stop-refused");

        doAnswer(call -> {
            when(viewer.getGameMode()).thenReturn(GameMode.CREATIVE);
            return null;
        }).when(viewer).setGameMode(GameMode.CREATIVE);
        commands.spectate(off);
        assertTrue(users.spectatorOrigin(id).isEmpty());
        verify(messages).send(viewer, "staff.spectate-off");
    }

    @Test void regionalOffChecksTheLeaseAndRemoteNameIsRefused() {
        var viewer = mock(Player.class);
        var messages = mock(MessageService.class);
        UUID id = UUID.randomUUID();
        when(viewer.getUniqueId()).thenReturn(id);
        when(viewer.getGameMode()).thenReturn(GameMode.SPECTATOR);
        var authority = new AtomicReference<Object>();
        var commands = new StaffCommands(ignored -> authority.get(), new UserStateService(),
                mock(ConfigurationManager.class), mock(PlatformScheduler.class), messages);
        var off = new CommandContext(viewer, "spectate", new String[]{"off"}, messages);
        commands.regionalSpectate(off);
        verify(messages).send(viewer, "error.action-recheck");
        verify(viewer, never()).setSpectatorTarget(any());

        authority.set(new Object());
        try (var bukkit = mockStatic(Bukkit.class)) {
            commands.regionalSpectate(new CommandContext(viewer, "spectate", new String[]{"Remote"}, messages));
            bukkit.verify(() -> Bukkit.getPlayerExact("Remote"));
        }
        verify(messages).send(viewer, "staff.spectate-regional-attachment-unavailable");
        verify(viewer, never()).setSpectatorTarget(any());
        doAnswer(call -> {
            when(viewer.getGameMode()).thenReturn(GameMode.SURVIVAL);
            return null;
        }).when(viewer).setGameMode(GameMode.SURVIVAL);
        commands.regionalSpectate(off);
        verify(viewer).setSpectatorTarget(null);
        verify(messages).send(viewer, "staff.spectate-off");
    }

    @Test void regionalFoliaAttachesTheNearbyTrackedTargetAndRestoresOriginalMode() {
        try (var fixture = new RegionalCameraFixture()) {
            fixture.named();
            assertSame(fixture.target, fixture.viewer.getSpectatorTarget());
            assertEquals(GameMode.SPECTATOR, fixture.mode.get());
            assertEquals(GameMode.CREATIVE, fixture.users.spectatorOrigin(fixture.viewerId).orElseThrow());
            verify(fixture.messages).send(eq(fixture.viewer), eq("staff.spectate-on"), anyMap());

            fixture.commands.regionalSpectate(new CommandContext(fixture.viewer, "spectate", new String[]{"off"}, fixture.messages));

            assertNull(fixture.viewer.getSpectatorTarget());
            assertEquals(GameMode.CREATIVE, fixture.mode.get());
            assertTrue(fixture.users.spectatorOrigin(fixture.viewerId).isEmpty());
        }
    }

    @Test void regionalFoliaDeniesAnEntityOwnedByAnotherRegionWithoutReadingItsState() {
        try (var fixture = new RegionalCameraFixture()) {
            when(fixture.ownership.isOwnedByCurrentRegion(fixture.target)).thenReturn(false);
            fixture.named();

            verify(fixture.target, never()).isOnline();
            verify(fixture.target, never()).getWorld();
            verify(fixture.target, never()).getTrackedBy();
            fixture.assertUnavailable();
        }
    }

    @Test void regionalFoliaDeniesAttachmentWithoutTheNativeEntityOwnershipApi() {
        try (var fixture = new RegionalCameraFixture()) {
            var unsupported = mock(Server.class);
            fixture.bukkit.when(Bukkit::getServer).thenReturn(unsupported);
            fixture.named();

            verify(fixture.target, never()).isOnline();
            verify(fixture.target, never()).getTrackedBy();
            fixture.assertUnavailable();
        }
    }

    @Test void regionalFoliaRefusesHiddenAndUntrackedTargets() {
        try (var fixture = new RegionalCameraFixture()) {
            when(fixture.viewer.canSee(fixture.target)).thenReturn(false);
            fixture.named();
            fixture.assertUnavailable();
            verify(fixture.target, never()).getTrackedBy();

            clearInvocations(fixture.messages);
            when(fixture.viewer.canSee(fixture.target)).thenReturn(true);
            when(fixture.target.getTrackedBy()).thenReturn(Set.of());
            fixture.named();
            fixture.assertUnavailable();
        }
    }

    @Test void regionalFoliaRechecksAuthorityAfterTheGameModeEventAndRestoresThePreviousMode() {
        try (var fixture = new RegionalCameraFixture()) {
            doAnswer(call -> {
                GameMode next = call.getArgument(0);
                fixture.mode.set(next);
                if (next == GameMode.SPECTATOR) fixture.targetAuthority.set(null);
                return null;
            }).when(fixture.viewer).setGameMode(any());
            fixture.named();

            verify(fixture.viewer, never()).setSpectatorTarget(any());
            verify(fixture.messages, never()).send(eq(fixture.viewer), eq("staff.spectate-on"), anyMap());
            verify(fixture.messages).send(fixture.viewer, "staff.spectate-start-refused");
            assertEquals(GameMode.CREATIVE, fixture.mode.get());
            assertTrue(fixture.users.spectatorOrigin(fixture.viewerId).isEmpty());
        }
    }

    @Test void regionalFoliaDoesNotClaimSuccessWhenTheNativeStartEventIsVetoed() {
        try (var fixture = new RegionalCameraFixture()) {
            doNothing().when(fixture.viewer).setSpectatorTarget(fixture.target);
            fixture.named();

            verify(fixture.viewer).setSpectatorTarget(fixture.target);
            verify(fixture.messages, never()).send(eq(fixture.viewer), eq("staff.spectate-on"), anyMap());
            verify(fixture.messages).send(fixture.viewer, "staff.spectate-start-refused");
            assertEquals(GameMode.CREATIVE, fixture.mode.get());
        }
    }

    @Test void regionalCameraEndsOnItsViewerWhenTargetAuthorityIsLost() {
        try (var fixture = new RegionalCameraFixture()) {
            fixture.named();
            assertTrue(fixture.commands.regionalCameraActive(fixture.viewerId));
            var callback = org.mockito.ArgumentCaptor.forClass(Runnable.class);
            verify(fixture.scheduler).runEntity(eq(fixture.viewer), callback.capture(), any());

            fixture.targetAuthority.set(null);
            callback.getValue().run();

            assertFalse(fixture.commands.regionalCameraActive(fixture.viewerId));
            assertNull(fixture.viewer.getSpectatorTarget());
            assertEquals(GameMode.CREATIVE, fixture.mode.get());
        }
    }

    @Test void nearbyNativeTargetInAnotherManagedRegionIsRefusedBeforeModeChange() {
        try (var fixture = new RegionalCameraFixture()) {
            fixture.commands.regionalSpectate(new CommandContext(fixture.viewer, "spectate",
                    new String[]{"Target"}, fixture.messages), ignored -> false, (viewer, target) -> false);
            fixture.assertUnavailable();
        }
    }

    public interface FoliaOwnership {
        boolean isOwnedByCurrentRegion(Entity entity);
    }

    private static final class RegionalCameraFixture implements AutoCloseable {
        final Player viewer = mock(Player.class);
        final Player target = mock(Player.class);
        final MessageService messages = mock(MessageService.class);
        final UserStateService users = new UserStateService();
        final UUID viewerId = UUID.randomUUID(), targetId = UUID.randomUUID();
        final Object viewerAuthority = new Object();
        final AtomicReference<Object> targetAuthority = new AtomicReference<>(new Object());
        final AtomicReference<GameMode> mode = new AtomicReference<>(GameMode.CREATIVE);
        final PlatformScheduler scheduler = mock(PlatformScheduler.class);
        final StaffCommands commands;
        final MockedStatic<Bukkit> bukkit;
        final FoliaOwnership ownership;

        RegionalCameraFixture() {
            when(scheduler.isFolia()).thenReturn(true);
            var configs = mock(ConfigurationManager.class);
            when(configs.file("modules/staff/config.yml")).thenReturn(new YamlConfiguration());
            commands = new StaffCommands(id -> viewerId.equals(id) ? viewerAuthority
                    : targetId.equals(id) ? targetAuthority.get() : null, users, configs, scheduler, messages);
            when(viewer.getUniqueId()).thenReturn(viewerId);
            when(target.getUniqueId()).thenReturn(targetId);
            when(viewer.isOnline()).thenReturn(true);
            when(target.isOnline()).thenReturn(true);
            when(target.getName()).thenReturn("Target");
            when(viewer.canSee(target)).thenReturn(true);
            when(viewer.hasPermission("essentialsdx.command.spectate")).thenReturn(true);
            when(target.getTrackedBy()).thenReturn(Set.of(viewer));
            var world = mock(World.class);
            when(viewer.getWorld()).thenReturn(world);
            when(target.getWorld()).thenReturn(world);
            when(viewer.getGameMode()).thenAnswer(ignored -> mode.get());
            doAnswer(call -> { mode.set(call.getArgument(0)); return null; }).when(viewer).setGameMode(any());
            mockCamera(viewer);

            var server = mock(Server.class, withSettings().extraInterfaces(FoliaOwnership.class));
            ownership = (FoliaOwnership) server;
            when(ownership.isOwnedByCurrentRegion(viewer)).thenReturn(true);
            when(ownership.isOwnedByCurrentRegion(target)).thenReturn(true);
            bukkit = mockStatic(Bukkit.class);
            bukkit.when(Bukkit::getServer).thenReturn(server);
            bukkit.when(() -> Bukkit.getPlayerExact("Target")).thenReturn(target);
        }

        void named() {
            commands.regionalSpectate(new CommandContext(viewer, "spectate", new String[]{"Target"}, messages));
        }

        void assertUnavailable() {
            verify(messages).send(viewer, "staff.spectate-regional-attachment-unavailable");
            verify(viewer, never()).setGameMode(any());
            verify(viewer, never()).setSpectatorTarget(any());
            assertEquals(GameMode.CREATIVE, mode.get());
        }

        @Override public void close() { bukkit.close(); }
    }

    private static void mockCamera(Player player) {
        var camera = new AtomicReference<org.bukkit.entity.Entity>();
        when(player.getSpectatorTarget()).thenAnswer(ignored -> camera.get());
        doAnswer(call -> { camera.set(call.getArgument(0)); return null; }).when(player).setSpectatorTarget(any());
    }
}
