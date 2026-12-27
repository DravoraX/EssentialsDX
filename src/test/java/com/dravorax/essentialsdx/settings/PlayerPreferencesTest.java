package com.dravorax.essentialsdx.settings;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.scoreboard.Objective;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.ScoreboardManager;
import org.bukkit.scoreboard.Team;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PlayerPreferencesTest {
    @TempDir Path temp;

    @Test void savedPrivacySurvivesRestartAndStaleToggleCannotOverwriteIt() throws Exception {
        var configs = configs(new YamlConfiguration());
        var scheduler = owner();
        var id = UUID.randomUUID();
        var file = temp.resolve("settings.sqlite");
        try (var store = new PlayerPreferences(configs, scheduler, file)) {
            assertTrue(store.allows(id, Preference.PAYMENTS));
            assertTrue(store.change(id, Preference.PAYMENTS, true, false).join());
            assertFalse(store.change(id, Preference.PAYMENTS, true, true).join());
            assertTrue(store.allows(id, Preference.MESSAGES));
        }
        try (var reopened = new PlayerPreferences(configs, scheduler, file)) {
            assertFalse(reopened.allows(id, Preference.PAYMENTS));
            assertTrue(reopened.change(id, Preference.PAYMENTS, false, true).join());
            assertTrue(reopened.allows(id, Preference.PAYMENTS));
        }
    }

    @Test void chatOptOutRemovesOnlyTheViewerAndTheirOwnMessageRemainsVisible() throws Exception {
        var configs = configs(new YamlConfiguration());
        var scheduler = owner();
        var sender = player();
        var muted = player();
        var other = player();
        try (var store = new PlayerPreferences(configs, scheduler, temp.resolve("chat.sqlite"));
             var effects = new SettingsEffects(configs, scheduler, store, mock(MessageService.class))) {
            assertTrue(store.change(sender.getUniqueId(), Preference.CHAT, true, false).join());
            assertTrue(store.change(muted.getUniqueId(), Preference.CHAT, true, false).join());
            var event = mock(AsyncPlayerChatEvent.class);
            var recipients = new HashSet<>(Set.of(sender, muted, other));
            when(event.getPlayer()).thenReturn(sender);
            when(event.getRecipients()).thenReturn(recipients);

            effects.filterChat(event);

            assertEquals(Set.of(sender, other), recipients);
            verify(event, never()).setCancelled(true);
        }
    }

    @Test void disablingAnOptionRestoresOrdinaryBehaviorWithoutDeletingTheChoice() throws Exception {
        var yaml = new YamlConfiguration();
        var configs = configs(yaml);
        var id = UUID.randomUUID();
        try (var store = new PlayerPreferences(configs, owner(), temp.resolve("disabled.sqlite"))) {
            assertTrue(store.change(id, Preference.MESSAGES, true, false).join());
            assertFalse(store.allows(id, Preference.MESSAGES));
            yaml.set("options.messages.enabled", false);
            assertTrue(store.allows(id, Preference.MESSAGES));
            yaml.set("options.messages.enabled", true);
            assertFalse(store.allows(id, Preference.MESSAGES));
        }
    }

    @Test void naturalHostileSpawnsRespectConsentAndFoliaOwnership() throws Exception {
        var yaml = new YamlConfiguration();
        yaml.set("options.mob-spawns.enabled", true);
        var configs = configs(yaml);
        var scheduler = owner();
        var world = mock(org.bukkit.World.class);
        var spawn = new org.bukkit.Location(world, 0, 64, 0);
        var optOut = player();
        when(optOut.hasPermission(SettingsEffects.MOB_PERMISSION)).thenReturn(true);
        when(optOut.getLocation()).thenReturn(spawn.clone().add(3, 0, 0));
        var optIn = player();
        when(optIn.getLocation()).thenReturn(spawn.clone().add(5, 0, 0));
        var monster = mock(org.bukkit.entity.LivingEntity.class);
        when(monster.getSpawnCategory()).thenReturn(org.bukkit.entity.SpawnCategory.MONSTER);
        var event = mock(org.bukkit.event.entity.CreatureSpawnEvent.class);
        when(event.getEntity()).thenReturn(monster);
        when(event.getLocation()).thenReturn(spawn);
        when(event.getSpawnReason()).thenReturn(org.bukkit.event.entity.CreatureSpawnEvent.SpawnReason.NATURAL);
        try (var store = new PlayerPreferences(configs, scheduler, temp.resolve("spawns.sqlite"));
             var effects = new SettingsEffects(configs, scheduler, store, mock(MessageService.class))) {
            assertTrue(store.change(optOut.getUniqueId(), Preference.MOB_SPAWNS, true, false).join());
            when(world.getNearbyEntities(eq(spawn), anyDouble(), anyDouble(), anyDouble(), any()))
                    .thenReturn(java.util.List.of(optOut));
            effects.filterSpawn(event);
            verify(event).setCancelled(true);

            clearInvocations(event, world);
            when(world.getNearbyEntities(eq(spawn), anyDouble(), anyDouble(), anyDouble(), any()))
                    .thenReturn(java.util.List.of(optOut, optIn));
            effects.filterSpawn(event);
            verify(event, never()).setCancelled(true);

            clearInvocations(world);
            when(scheduler.isFolia()).thenReturn(true);
            effects.filterSpawn(event);
            verifyNoInteractions(world);
        }
    }

    @Test void sidebarDoesNotReplaceMainScoreboardObjectivesOrTeams() throws Exception {
        var yaml = new YamlConfiguration();
        yaml.set("options.scoreboard.default", true);
        var configs = configs(yaml);
        var scheduler = owner();
        var player = player();
        var manager = mock(ScoreboardManager.class);
        var main = mock(Scoreboard.class);
        var team = mock(Team.class);
        var objective = mock(Objective.class);
        when(manager.getMainScoreboard()).thenReturn(main);
        when(player.getScoreboard()).thenReturn(main);
        try (var bukkit = mockStatic(Bukkit.class);
             var store = new PlayerPreferences(configs, scheduler, temp.resolve("sidebar.sqlite"));
             var effects = new SettingsEffects(configs, scheduler, store, mock(MessageService.class))) {
            bukkit.when(Bukkit::getScoreboardManager).thenReturn(manager);
            assertTrue(effects.sidebarAvailable(player));

            when(main.getTeams()).thenReturn(Set.of(team));
            assertFalse(effects.sidebarAvailable(player));
            effects.refreshSidebar(player);

            when(main.getTeams()).thenReturn(Set.of());
            when(main.getObjectives()).thenReturn(Set.of(objective));
            assertFalse(effects.sidebarAvailable(player));
            effects.refreshSidebar(player);

            verify(manager, never()).getNewScoreboard();
            verify(player, never()).setScoreboard(any());
        }
    }

    @Test void sharedSnapshotCannotReturnAfterThePlayerSessionRetires() {
        var shared = mock(PlayerPreferences.SharedStore.class);
        when(shared.supports(Preference.CHAT)).thenReturn(true);
        var id = UUID.randomUUID();
        var oldSession = new CompletableFuture<Map<Preference, Boolean>>();
        var newSession = new CompletableFuture<Map<Preference, Boolean>>();
        when(shared.load(id)).thenReturn(oldSession, newSession);

        try (var store = new PlayerPreferences(configs(new YamlConfiguration()), owner(), shared)) {
            assertFalse(store.ready(id));
            assertFalse(store.allows(id, Preference.CHAT));
            assertTrue(store.hasOptOut(Preference.CHAT));
            var oldLoad = store.refresh(id);
            assertSame(oldLoad, store.refresh(id));
            store.retire(id);
            assertFalse(oldLoad.join());

            var newLoad = store.refresh(id);
            oldSession.complete(Map.of(Preference.CHAT, true));
            assertFalse(store.ready(id));
            assertFalse(store.allows(id, Preference.CHAT));
            newSession.complete(Map.of(Preference.CHAT, false));
            assertTrue(newLoad.join());
            assertTrue(store.ready(id));
            assertFalse(store.allows(id, Preference.CHAT));
        }
    }

    @Test void staleSharedToggleUpdatesTheViewWithoutOverwritingTheStoredChoice() {
        var shared = mock(PlayerPreferences.SharedStore.class);
        when(shared.supports(Preference.PAYMENTS)).thenReturn(true);
        var id = UUID.randomUUID();
        when(shared.load(id)).thenReturn(CompletableFuture.completedFuture(Map.of()));
        when(shared.change(id, Preference.PAYMENTS, true, false, true)).thenReturn(CompletableFuture.completedFuture(
                new PlayerPreferences.SharedChange(false, Map.of(Preference.PAYMENTS, false))));
        try (var store = new PlayerPreferences(configs(new YamlConfiguration()), owner(), shared)) {
            assertFalse(store.change(id, Preference.PAYMENTS, true, false).join());
            verify(shared, never()).change(any(), any(), anyBoolean(), anyBoolean(), anyBoolean());
            assertTrue(store.refresh(id).join());
            assertTrue(store.allows(id, Preference.PAYMENTS));
            assertFalse(store.change(id, Preference.PAYMENTS, true, false).join());
            assertFalse(store.allows(id, Preference.PAYMENTS));
        }
    }

    @Test void sharedReadFailuresCanRetryAndUnsupportedOptionsKeepTheirFeatureDefaults() {
        var shared = mock(PlayerPreferences.SharedStore.class);
        var id = UUID.randomUUID();
        when(shared.supports(Preference.MESSAGES)).thenReturn(true);
        when(shared.load(id)).thenReturn(
                CompletableFuture.failedFuture(new IllegalStateException("unavailable")),
                CompletableFuture.completedFuture(Map.of(Preference.CHAT, false)));
        try (var store = new PlayerPreferences(configs(new YamlConfiguration()), owner(), shared)) {
            assertThrows(java.util.concurrent.CompletionException.class, () -> store.refresh(id).join());
            assertFalse(store.allows(id, Preference.MESSAGES));
            assertTrue(store.refresh(id).join());
            assertTrue(store.allows(id, Preference.MESSAGES));
            assertFalse(store.available(Preference.CHAT));
            assertTrue(store.allows(id, Preference.CHAT));
        }
    }

    private static ConfigurationManager configs(YamlConfiguration yaml) {
        var configs = mock(ConfigurationManager.class);
        when(configs.file(PlayerPreferences.CONFIG)).thenReturn(yaml);
        when(configs.onReload(any())).thenReturn(() -> { });
        return configs;
    }

    private static PlatformScheduler owner() {
        var scheduler = mock(PlatformScheduler.class);
        doAnswer(call -> {call.<Runnable>getArgument(0).run(); return null;}).when(scheduler).runAsync(any(), any());
        return scheduler;
    }

    private static Player player() {
        var player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        return player;
    }
}
