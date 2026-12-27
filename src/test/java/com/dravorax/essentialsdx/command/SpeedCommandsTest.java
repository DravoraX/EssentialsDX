package com.dravorax.essentialsdx.command;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import com.dravorax.essentialsdx.user.PlayerSpeedRepository;
import com.dravorax.essentialsdx.user.PlayerSpeedRepository.Mode;
import com.dravorax.essentialsdx.user.PlayerSpeedRepository.Speeds;
import java.util.ArrayDeque;
import java.util.Map;
import java.util.Optional;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerJoinEvent;
import org.junit.jupiter.api.Test;

class SpeedCommandsTest {
    final Player player = mock(Player.class);
    final UUID id = UUID.randomUUID();
    final PlayerSpeedRepository store = mock(PlayerSpeedRepository.class);
    final PlatformScheduler scheduler = mock(PlatformScheduler.class);
    final ConfigurationManager configurations = mock(ConfigurationManager.class);
    final MessageService messages = mock(MessageService.class);
    final YamlConfiguration options = new YamlConfiguration(), utility = new YamlConfiguration();
    final Queue<Runnable> ownerTasks = new ArrayDeque<>();
    final SpeedCommands commands = new SpeedCommands(store, configurations, scheduler, messages);
    SpeedCommandsTest() {
        when(player.getUniqueId()).thenReturn(id); when(player.getName()).thenReturn("Tester");
        when(player.hasPermission(anyString())).thenReturn(true);
        when(configurations.file(SpeedCommands.CONFIG)).thenReturn(options);
        when(configurations.file("modules/utility/config.yml")).thenReturn(utility);
        doAnswer(call -> { ownerTasks.add(call.getArgument(1)); return null; })
                .when(scheduler).runEntity(eq(player), any(), any());
    }
    CommandContext context(String command, String... args) { return new CommandContext(player, command, args, messages); }
    void join() { commands.onJoin(new PlayerJoinEvent(player, "joined")); }
    void drain() { while (!ownerTasks.isEmpty()) ownerTasks.remove().run(); }

    @Test void durableCommitAndOwnerAuthorizationPrecedeApplyAndSuccess() {
        var save = new CompletableFuture<Speeds>(); when(store.change(id, Mode.WALK, 4)).thenReturn(save);
        commands.walk(context("walkspeed", "4")); verifyNoInteractions(store);
        ownerTasks.remove().run(); verify(store).change(id, Mode.WALK, 4); verify(player, never()).setWalkSpeed(anyFloat());
        when(store.find(id)).thenReturn(Optional.of(new Speeds(4, null)));
        save.complete(new Speeds(4, null)); verify(player, never()).setWalkSpeed(anyFloat());
        ownerTasks.remove().run(); verify(player).setWalkSpeed(.4f); verifyNoInteractions(messages);
        drain(); verify(messages).send(player, "utility.speed", Map.of("type", "Walk", "value", 4, "player", "Tester"));
        verify(player, never()).setFlySpeed(anyFloat());
    }

    @Test void otherTargetRequiresOthersAndNeverQueriesActorFromTargetOrStorageCallback() {
        var other = mock(Player.class); var otherId = UUID.randomUUID();
        when(other.getUniqueId()).thenReturn(otherId); when(other.getName()).thenReturn("Other");
        Queue<Runnable> targetTasks = new ArrayDeque<>();
        doAnswer(call -> { targetTasks.add(call.getArgument(1)); return null; })
                .when(scheduler).runEntity(eq(other), any(), any());
        var save = new CompletableFuture<Speeds>(); when(store.change(otherId, Mode.WALK, 4)).thenReturn(save);
        try (var bukkit = mockStatic(org.bukkit.Bukkit.class)) {
            bukkit.when(() -> org.bukkit.Bukkit.getPlayerExact("Other")).thenReturn(other);
            when(player.hasPermission("essentialsdx.command.walkspeed.others")).thenReturn(false);
            commands.walk(context("walkspeed", "4", "Other")); drain();
            verifyNoInteractions(store); assertTrue(targetTasks.isEmpty());
            when(player.hasPermission("essentialsdx.command.walkspeed.others")).thenReturn(true);
            commands.walk(context("walkspeed", "4", "Other")); ownerTasks.remove().run();
            clearInvocations(player); targetTasks.remove().run(); verifyNoInteractions(player);
            when(store.find(otherId)).thenReturn(Optional.of(new Speeds(4, null)));
            save.complete(new Speeds(4, null)); verifyNoInteractions(player);
            ownerTasks.remove().run(); clearInvocations(player); targetTasks.remove().run();
            verifyNoInteractions(player); verify(other).setWalkSpeed(.4f);
            drain(); verify(messages).send(player, "utility.speed", Map.of("type", "Walk", "value", 4, "player", "Other"));
        }
    }

    @Test void permissionRevokedDuringSavePreventsLiveMutation() {
        var save = new CompletableFuture<Speeds>(); when(store.change(id, Mode.FLY, 3)).thenReturn(save);
        commands.fly(context("flyspeed", "3")); ownerTasks.remove().run();
        when(player.hasPermission("essentialsdx.command.flyspeed")).thenReturn(false);
        save.complete(new Speeds(null, 3)); drain();
        verify(player, never()).setFlySpeed(anyFloat()); verify(messages).send(player, "utility.speed-saved-not-applied");
    }

    @Test void failedSaveAndBusyAdmissionCannotChangeSpeed() {
        when(store.change(id, Mode.WALK, 4)).thenReturn(CompletableFuture.failedFuture(new IllegalStateException("busy")));
        commands.walk(context("walkspeed", "4")); drain();
        verify(player, never()).setWalkSpeed(anyFloat()); verify(messages).send(player, "utility.speed-save-failed");
    }

    @Test void newerSavedValueCannotBeOverwrittenByOldCallback() {
        var save = new CompletableFuture<Speeds>(); when(store.change(id, Mode.WALK, 4)).thenReturn(save);
        commands.walk(context("walkspeed", "4")); ownerTasks.remove().run();
        when(store.find(id)).thenReturn(Optional.of(new Speeds(5, null))); save.complete(new Speeds(4, null)); drain();
        verify(player, never()).setWalkSpeed(anyFloat()); verify(messages).send(player, "utility.speed-superseded");
    }

    @Test void levelBoundsAreWholeNumbersAndConfiguredCapsAreEnforced() {
        for (String invalid : new String[]{"0", "11", "-1", "NaN", "1.5", "2147483648"})
            commands.walk(context("walkspeed", invalid));
        verifyNoInteractions(store); assertTrue(ownerTasks.isEmpty());
        options.set("maximum-walk-level", 3); commands.walk(context("walkspeed", "4")); drain();
        verifyNoInteractions(store); verify(player, never()).setWalkSpeed(anyFloat());
        verify(messages).send(player, "utility.speed-limit", Map.of("type", "Walk", "maximum", 3));
    }

    @Test void sessionOnlyModeDoesNotWriteAndFlySpeedNeverGrantsFlight() {
        options.set("persistence-enabled", false); commands.fly(context("flyspeed", "3")); drain();
        verify(player).setFlySpeed(.3f); verifyNoInteractions(store);
        verify(player, never()).setAllowFlight(anyBoolean()); verify(player, never()).setFlying(anyBoolean());
    }

    @Test void automaticSpeedSelectsTargetFlyingState() {
        options.set("persistence-enabled", false); when(player.isFlying()).thenReturn(true);
        commands.speed(context("speed", "2")); drain(); verify(player).setFlySpeed(.2f);
        when(player.isFlying()).thenReturn(false); commands.speed(context("speed", "3")); drain(); verify(player).setWalkSpeed(.3f);
    }

    @Test void resetUsesDefaultsWithinCapsAndOnlyResetsSelectedMode() {
        options.set("persistence-enabled", false); options.set("maximum-walk-level", 1);
        commands.walk(context("walkspeed", "reset")); drain(); verify(player).setWalkSpeed(.1f);
        verify(player, never()).setFlySpeed(anyFloat());
    }

    @Test void joinRestoresIndependentSavedModesWithinNewCapsOnEventOwner() {
        options.set("maximum-walk-level", 3); options.set("maximum-fly-level", 2);
        when(store.find(id)).thenReturn(Optional.of(new Speeds(7, 4))); join();
        verify(player).setWalkSpeed(.3f); verify(player).setFlySpeed(.2f);
        verify(player, never()).setAllowFlight(anyBoolean()); verifyNoInteractions(scheduler);
    }

    @Test void joinRequiresAvailableCommandAndCurrentPermissionByDefault() {
        when(store.find(id)).thenReturn(Optional.of(new Speeds(4, 3)));
        when(player.hasPermission(anyString())).thenReturn(false); join();
        verify(player).setWalkSpeed(.2f); verify(player).setFlySpeed(.1f);
        when(player.hasPermission("essentialsdx.command.walkspeed")).thenReturn(true); join(); verify(player).setWalkSpeed(.4f);
        utility.set("commands.walkspeed", false); clearInvocations(player); join();
        verify(player).setWalkSpeed(.2f); verify(player, never()).setWalkSpeed(.4f);
    }

    @Test void ownerCanRestoreAssignedSpeedsWithoutCommandGrantsButNotWithDisabledModule() {
        when(store.find(id)).thenReturn(Optional.of(new Speeds(4, null)));
        when(player.hasPermission(anyString())).thenReturn(false); options.set("restore-requires-permission", false);
        join(); verify(player).setWalkSpeed(.4f); verify(player, never()).setFlySpeed(anyFloat());
        clearInvocations(player); utility.set("enabled", false); join(); verify(player, never()).setWalkSpeed(anyFloat());
        utility.set("enabled", true); utility.set("commands.speed", false); utility.set("commands.walkspeed", false);
        join(); verify(player, never()).setWalkSpeed(anyFloat());
    }

    @Test void restoreAndPersistenceSwitchesDoNotTouchOtherSpeedPlugins() {
        for (String key : new String[]{"enabled", "restore-on-join", "persistence-enabled"}) {
            options.set(key, false); join(); verifyNoInteractions(store); options.set(key, true);
        }
        verify(player, never()).setWalkSpeed(anyFloat()); verify(player, never()).setFlySpeed(anyFloat());
    }

    @Test void regionalOwnershipMustSurviveTheFullDurableCommand() {
        var authority = new AtomicReference<>("source");
        var regional = new SpeedCommands(store, configurations, scheduler, messages, ignored -> authority.get());
        var save = new CompletableFuture<Speeds>();
        when(store.change(id, Mode.WALK, 4)).thenReturn(save);
        when(store.find(id)).thenReturn(Optional.of(new Speeds(4, null)));
        regional.walk(context("walkspeed", "4"));
        ownerTasks.remove().run();
        verify(store).change(id, Mode.WALK, 4);
        authority.set("destination");
        save.complete(new Speeds(4, null));
        drain();
        verify(player, never()).setWalkSpeed(anyFloat());
        verify(messages).send(player, "utility.speed-saved-not-applied");
    }

    @Test void regionalJoinRechecksAuthorityAfterLoadingAndRestoresOnlyTheCurrentSession() {
        var authority = new AtomicReference<>("source");
        var regional = new SpeedCommands(store, configurations, scheduler, messages, ignored -> authority.get());
        var loading = new CompletableFuture<Speeds>();
        when(player.isOnline()).thenReturn(true);
        when(store.refresh(id)).thenReturn(loading);
        when(store.find(id)).thenReturn(Optional.of(new Speeds(4, 5)));
        regional.restore(player);
        authority.set("destination");
        loading.complete(new Speeds(1, 2));
        drain();
        verify(player, never()).setWalkSpeed(anyFloat());
        regional.restore(player);
        drain();
        verify(player).setWalkSpeed(.4f);
        verify(player).setFlySpeed(.5f);
    }
}
