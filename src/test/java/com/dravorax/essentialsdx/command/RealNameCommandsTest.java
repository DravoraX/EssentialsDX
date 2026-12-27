package com.dravorax.essentialsdx.command;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import com.dravorax.essentialsdx.user.PlayerProfileRepository;
import com.dravorax.essentialsdx.user.UserStateService;
import java.util.*;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

class RealNameCommandsTest {
    private static final class Fixture implements AutoCloseable {
        final Player actor = mock(Player.class), target = mock(Player.class);
        final UUID actorId = UUID.randomUUID(), targetId = UUID.randomUUID();
        final PlayerProfileRepository profiles = mock(PlayerProfileRepository.class);
        final UserStateService users = new UserStateService();
        final MessageService messages = mock(MessageService.class);
        final PlatformScheduler scheduler = mock(PlatformScheduler.class);
        final NicknameCommands commands = new NicknameCommands(profiles, users, mock(ConfigurationManager.class), scheduler, messages);
        final org.mockito.MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class);
        Fixture() {
            when(actor.getUniqueId()).thenReturn(actorId); when(target.getUniqueId()).thenReturn(targetId);
            when(actor.getName()).thenReturn("Actor"); when(target.getName()).thenReturn("Target");
            when(actor.canSee(target)).thenReturn(true);
            bukkit.when(Bukkit::getOnlinePlayers).thenReturn(List.of(target));
            doAnswer(call -> { fail("No mutable cross-region displayName read"); return null; }).when(target).getDisplayName();
            doAnswer(call -> { fail("No remote permission-provider read"); return false; }).when(target).hasPermission(anyString());
        }
        void nickname(String value) { when(profiles.find(targetId)).thenReturn(Optional.of(
                new PlayerProfileRepository.Profile(targetId, "Target", 1, 2, 3, value))); }
        void lookup(CommandSender sender, String... words) { assertTrue(commands.realName(new CommandContext(sender, "realname", words, messages))); }
        @Override public void close() { verifyNoInteractions(scheduler); bukkit.close(); }
    }
    @Test void completeColoredMultiwordNicknameUsesCommittedCacheWithoutRemoteEntityReads() {
        try (var f = new Fixture()) { f.nickname("§aEmerald Knight"); f.lookup(f.actor, "emerald", "knight");
            verify(f.messages).send(f.actor, "nick.realname", Map.of("nickname", "emerald knight", "player", "Target")); }
    }
    @Test void canonicalVanishHidesPlayerBeforeNativeVisibilityCallbackHasApplied() {
        try (var f = new Fixture()) { f.nickname("Hidden"); f.users.toggleVanish(f.targetId); f.lookup(f.actor, "Hidden");
            verify(f.messages).send(f.actor, "nick.unknown", Map.of("nickname", "Hidden")); verifyNoInteractions(f.profiles); }
    }
    @Test void staffBypassCanResolveEssentialsVanishOnlyWhenNativelyVisible() {
        try (var f = new Fixture()) { f.nickname("Hidden"); f.users.toggleVanish(f.targetId);
            when(f.actor.hasPermission("essentialsdx.vanish.see")).thenReturn(true); f.lookup(f.actor, "Hidden");
            verify(f.messages).send(f.actor, "nick.realname", Map.of("nickname", "Hidden", "player", "Target")); }
    }
    @Test void anotherPluginsNativeHideIsNotOverriddenByEssentialsStaffBypass() {
        try (var f = new Fixture()) { f.nickname("Hidden"); when(f.actor.canSee(f.target)).thenReturn(false);
            when(f.actor.hasPermission("essentialsdx.vanish.see")).thenReturn(true); f.lookup(f.actor, "Hidden");
            verify(f.messages).send(f.actor, "nick.unknown", Map.of("nickname", "Hidden")); verifyNoInteractions(f.profiles); }
    }
    @Test void vanishedViewerCanResolveOwnNicknameWithoutNativeSelfVisibility() {
        try (var f = new Fixture()) { f.nickname("Hidden"); f.users.toggleVanish(f.targetId);
            // A player may inspect their own nickname; no target permission-provider read is needed.
            when(f.actor.getUniqueId()).thenReturn(f.targetId); f.lookup(f.actor, "Hidden");
            verify(f.messages).send(f.actor, "nick.realname", Map.of("nickname", "Hidden", "player", "Target")); }
    }
    @Test void missingOrResetNicknameFallsBackToAccountName() {
        try (var f = new Fixture()) { f.lookup(f.actor, "Target");
            verify(f.messages).send(f.actor, "nick.realname", Map.of("nickname", "Target", "player", "Target")); }
        try (var f = new Fixture()) { f.nickname(null); f.lookup(f.actor, "Target");
            verify(f.messages).send(f.actor, "nick.realname", Map.of("nickname", "Target", "player", "Target")); }
    }
    @Test void hiddenDuplicateCannotMaskTheVisibleMatch() {
        try (var f = new Fixture()) { f.nickname("Shared"); f.users.toggleVanish(f.targetId);
            when(f.profiles.find(f.actorId)).thenReturn(Optional.of(new PlayerProfileRepository.Profile(f.actorId, "Actor", 1, 2, 3, "Shared")));
            f.bukkit.when(Bukkit::getOnlinePlayers).thenReturn(List.of(f.target, f.actor)); f.lookup(f.actor, "Shared");
            verify(f.messages).send(f.actor, "nick.realname", Map.of("nickname", "Shared", "player", "Actor")); }
    }
    @Test void nonPlayerSenderWithoutVanishBypassCannotRevealHiddenNickname() {
        try (var f = new Fixture()) { f.nickname("Hidden"); f.users.toggleVanish(f.targetId);
            var sender = mock(CommandSender.class); f.lookup(sender, "Hidden");
            verify(f.messages).send(sender, "nick.unknown", Map.of("nickname", "Hidden")); }
    }
    @Test void authorizedConsoleCanResolveNicknameFromCache() {
        try (var f = new Fixture()) { f.nickname("Emerald Knight"); f.users.toggleVanish(f.targetId);
            var sender = mock(CommandSender.class); when(sender.hasPermission("essentialsdx.vanish.see")).thenReturn(true);
            f.lookup(sender, "Emerald", "Knight");
            verify(f.messages).send(sender, "nick.realname", Map.of("nickname", "Emerald Knight", "player", "Target")); }
    }
    @Test void noArgumentShowsUsageWithoutEnumeratingPlayers() {
        try (var f = new Fixture()) { f.lookup(f.actor);
            verify(f.messages).send(f.actor, "error.invalid-arguments", Map.of("usage", "/realname <nickname>"));
            f.bukkit.verify(Bukkit::getOnlinePlayers, never()); }
    }
}
