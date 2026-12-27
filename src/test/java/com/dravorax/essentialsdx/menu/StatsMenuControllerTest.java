package com.dravorax.essentialsdx.menu;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.dravorax.essentialsdx.command.CommandContext;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.economy.EconomyService;
import com.dravorax.essentialsdx.economy.SqlEconomyService;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import com.dravorax.essentialsdx.user.UserStateService;
import java.math.BigDecimal;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Statistic;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

class StatsMenuControllerTest {
    @Test
    void configuredFieldsKeepOrderAndExplicitEmptyList() {
        final var config = new YamlConfiguration();
        assertEquals(List.of(StatsMenuController.Field.MONEY, StatsMenuController.Field.KILLS,
                StatsMenuController.Field.DEATHS, StatsMenuController.Field.PLAYTIME), StatsMenuController.fields(config));
        config.set("fields", List.of("deaths", "money", "mob-kills"));
        assertEquals(List.of(StatsMenuController.Field.DEATHS, StatsMenuController.Field.MONEY,
                StatsMenuController.Field.MOB_KILLS), StatsMenuController.fields(config));
        config.set("fields", List.of());
        assertTrue(StatsMenuController.fields(config).isEmpty());
    }

    @Test
    void malformedAndDuplicateFieldIdsAreReportedByFile() {
        final var config = new YamlConfiguration();
        config.set("fields", List.of("money", "money", 42));
        final var errors = StatsMenuController.validate(config);
        assertTrue(errors.stream().anyMatch(text -> text.contains("config.yml: fields repeats money")));
        assertTrue(errors.stream().anyMatch(text -> text.contains("config.yml: fields contains")));
        config.set("fields", "money");
        assertEquals(List.of("modules/stats/config.yml: fields must be a YAML list."), StatsMenuController.validate(config));
    }

    @Test
    void playtimeUsesVanillaTicksAndFormatsWholeUnits() {
        assertEquals("0s", StatsMenuController.playtime(-20));
        assertEquals("59s", StatsMenuController.playtime(1_199));
        assertEquals("1m 5s", StatsMenuController.playtime(1_300));
        assertEquals("1h 1m", StatsMenuController.playtime(73_200));
        assertEquals("1d 2h", StatsMenuController.playtime(1_872_000));
    }

    @Test
    void preferenceRemovesReadsAndUnavailableMoneyDoesNotInventABalance() {
        final EconomyService economy = mock(EconomyService.class);
        try (var f = new Fixture(economy)) {
            f.config.set("fields", List.of("playtime", "money"));
            f.economyConfig.set("enabled", false);
            when(f.player.getStatistic(Statistic.PLAY_ONE_MINUTE)).thenReturn(1_300);
            f.run();
            verifyNoInteractions(economy);
            verify(f.player, times(1)).getStatistic(Statistic.PLAY_ONE_MINUTE);
            verify(f.player, never()).getStatistic(Statistic.DEATHS);
            assertEquals(List.of("profile", "playtime", "money", "close"), f.rendered);
            assertEquals("1m 5s", f.values.get("playtime").get("value"));
            assertEquals("Unavailable", f.values.get("money").get("value"));
        }
    }

    @Test
    void sqlReadsUseCapturedIdentityAndFinishOnTheViewer() {
        final SqlEconomyService sql = mock(SqlEconomyService.class);
        try (var f = new Fixture(sql)) {
            final UUID id = f.player.getUniqueId();
            f.config.set("fields", List.of("money"));
            when(sql.balance(id, "Player")).thenReturn(new BigDecimal("42.10"));
            when(sql.format(any())).thenReturn("$42.10");
            f.run();
            f.run();
            assertEquals(1, f.worker.size());
            verifyNoInteractions(sql);
            f.worker.removeFirst().run();
            assertTrue(f.presented.isEmpty());
            verify(sql).balance(id, "Player");
            verify(sql, never()).balance(any());
            f.drain();
            assertEquals(1, f.presented.size());
            assertEquals("$42.10", f.values.get("money").get("value"));
        }
    }

    @Test
    void concurrentViewerReadsUseTheConfiguredBoundAndReleaseAdmission() {
        final SqlEconomyService sql = mock(SqlEconomyService.class);
        try (var f = new Fixture(sql)) {
            f.config.set("fields", List.of("money"));
            for (int index = 0; index < 128; index++) {
                when(f.player.getUniqueId()).thenReturn(UUID.randomUUID());
                when(f.view.getTopInventory()).thenReturn(mock(Inventory.class));
                f.run();
            }
            assertEquals(128, f.worker.size());
            when(f.player.getUniqueId()).thenReturn(UUID.randomUUID());
            when(f.view.getTopInventory()).thenReturn(mock(Inventory.class));
            f.run();
            assertEquals(128, f.worker.size());
            verify(f.messages).sendRaw(eq(f.player), anyString());
            f.worker.removeFirst().run();
            f.drain();
            f.run();
            assertEquals(128, f.worker.size());
            f.config.set("maximum-pending-reads", 2);
            when(f.player.getUniqueId()).thenReturn(UUID.randomUUID());
            when(f.view.getTopInventory()).thenReturn(mock(Inventory.class));
            f.run();
            assertEquals(128, f.worker.size());
        }
    }

    @Test
    void pendingReadLimitIsValidatedIndependentlyOfFields() {
        final var config = new YamlConfiguration();
        for (Object invalid : List.of(0, 257, "128", 1.5)) {
            config.set("maximum-pending-reads", invalid);
            assertTrue(StatsMenuController.validate(config).stream()
                    .anyMatch(error -> error.contains("maximum-pending-reads")));
        }
        for (int valid : List.of(1, 128, 256)) {
            config.set("maximum-pending-reads", valid);
            assertTrue(StatsMenuController.validate(config).isEmpty());
        }
    }

    @Test
    void sqlCompletionNeverReopensAClosedReplacedOrUnauthorizedMenu() {
        for (int scenario = 0; scenario < 4; scenario++) {
            final SqlEconomyService sql = mock(SqlEconomyService.class);
            try (var f = new Fixture(sql)) {
                f.config.set("fields", List.of("money", "kills"));
                when(sql.balance(any(UUID.class), anyString())).thenThrow(new IllegalStateException("Unavailable"));
                f.run();
                f.worker.removeFirst().run();
                switch (scenario) {
                    case 0 -> when(f.view.getTopInventory()).thenReturn(mock(Inventory.class));
                    case 1 -> when(f.player.hasPermission(StatsMenuController.PERMISSION)).thenReturn(false);
                    case 2 -> when(f.configurations.revision()).thenReturn(2L);
                    default -> when(f.player.isOnline()).thenReturn(false);
                }
                f.drain();
                assertTrue(f.presented.isEmpty());
            }
        }
    }

    @Test
    void closingLoadingScreenDoesNotAllowAnotherConcurrentSqlRead() {
        final SqlEconomyService sql = mock(SqlEconomyService.class);
        try (var f = new Fixture(sql)) {
            f.config.set("fields", List.of("money"));
            f.run();
            when(f.view.getTopInventory()).thenReturn(mock(Inventory.class));
            f.run();
            assertEquals(1, f.worker.size());
            f.worker.removeFirst().run();
            f.drain();
            assertTrue(f.presented.isEmpty());
            f.run();
            assertEquals(1, f.worker.size());
        }
    }

    @Test
    void budgetedSqlFailureShowsOtherConfiguredStats() {
        final SqlEconomyService sql = mock(SqlEconomyService.class);
        try (var f = new Fixture(sql)) {
            f.config.set("fields", List.of("money", "kills"));
            when(f.player.getStatistic(Statistic.PLAYER_KILLS)).thenReturn(8_745);
            when(sql.balance(any(UUID.class), anyString())).thenThrow(new IllegalStateException("Unavailable"));
            f.run();
            f.worker.removeFirst().run();
            f.drain();
            assertEquals(1, f.presented.size());
            assertEquals("Unavailable", f.values.get("money").get("value"));
            assertEquals("8,745", f.values.get("kills").get("value"));
        }
    }

    @Test
    void namedSelfNeedsOnlyBasePermissionAndOtherNamesRequireSeparateAccess() {
        try (var f = new Fixture(mock(EconomyService.class))) {
            f.config.set("fields", List.of("kills"));
            f.run("pLaYeR");
            assertEquals("Player", f.values.get("profile").get("player"));
            assertEquals(1, f.presented.size());
            f.run("OtherPlayer");
            verify(f.messages).send(f.player, "error.no-permission");
            f.bukkit.verify(() -> Bukkit.getPlayerExact("OtherPlayer"), never());
            assertTrue(f.subject.isEmpty());
            assertEquals(1, f.presented.size());
        }
    }

    @Test
    void otherPlayerStatsCaptureOnSubjectOwnerThenShowOnViewerOwner() {
        final SqlEconomyService sql = mock(SqlEconomyService.class);
        try (var f = new Fixture(sql)) {
            final Player target = f.target("Neighbor");
            final UUID id = target.getUniqueId();
            f.config.set("fields", List.of("kills", "money"));
            when(f.player.hasPermission(StatsMenuController.OTHERS_PERMISSION)).thenReturn(true);
            when(f.player.hasPermission("essentialsdx.command.balance.others")).thenReturn(true);
            when(target.getStatistic(Statistic.PLAYER_KILLS)).thenReturn(12);
            when(sql.balance(id, "Neighbor")).thenReturn(BigDecimal.TEN);
            when(sql.format(BigDecimal.TEN)).thenReturn("$10");

            f.run("Neighbor");
            f.run("Neighbor");
            assertEquals(1, f.subject.size());
            verify(target, never()).getStatistic(any(Statistic.class));
            assertTrue(f.worker.isEmpty());
            f.subject.removeFirst().run();
            verify(target).getStatistic(Statistic.PLAYER_KILLS);
            verify(f.player, never()).getStatistic(Statistic.PLAYER_KILLS);
            f.worker.removeFirst().run();
            verify(sql).balance(id, "Neighbor");
            assertTrue(f.presented.isEmpty());
            f.drain();

            assertEquals(1, f.presented.size());
            assertEquals("Neighbor", f.values.get("profile").get("player"));
            assertEquals("12", f.values.get("kills").get("value"));
            assertEquals("$10", f.values.get("money").get("value"));
        }
    }

    @Test
    void otherPlayerBalanceStaysPrivateWithoutItsOwnPermission() {
        final SqlEconomyService sql = mock(SqlEconomyService.class);
        try (var f = new Fixture(sql)) {
            f.target("Neighbor");
            when(f.player.hasPermission(StatsMenuController.OTHERS_PERMISSION)).thenReturn(true);
            f.run("Neighbor");
            f.subject.removeFirst().run();
            f.drain();
            assertEquals(1, f.presented.size());
            assertEquals("Private", f.values.get("money").get("value"));
            assertTrue(f.worker.isEmpty());
            verifyNoInteractions(sql);
        }
    }

    @Test
    void targetLookupAndSuggestionsDoNotExposeProtectedOrHiddenPlayers() {
        try (var f = new Fixture(mock(EconomyService.class))) {
            final Player target = f.target("Neighbor");
            f.bukkit.when(Bukkit::getOnlinePlayers).thenAnswer(call -> List.of(f.player, target));
            when(f.player.hasPermission(StatsMenuController.OTHERS_PERMISSION)).thenReturn(true);
            f.users.toggleVanish(target.getUniqueId());
            assertEquals(List.of("Player"), f.controller.suggestions(f.context("")));
            f.run("Neighbor");
            verify(f.messages).send(f.player, "error.player-not-found", Map.of("player", "Neighbor"));
            assertTrue(f.subject.isEmpty());
            when(f.player.hasPermission("essentialsdx.vanish.see")).thenReturn(true);
            assertEquals(List.of("Neighbor", "Player"), f.controller.suggestions(f.context("")));
            when(f.player.canSee(target)).thenReturn(false);
            assertEquals(List.of("Player"), f.controller.suggestions(f.context("")));
        }
    }

    @Test
    void pendingTargetDoesNotShowAfterPermissionRevocationVanishOrReconnect() {
        for (int scenario = 0; scenario < 3; scenario++) {
            try (var f = new Fixture(mock(EconomyService.class))) {
                final Player target = f.target("Neighbor");
                final UUID id = target.getUniqueId();
                f.config.set("fields", List.of("kills"));
                when(f.player.hasPermission(StatsMenuController.OTHERS_PERMISSION)).thenReturn(true);
                f.run("Neighbor");
                f.subject.removeFirst().run();
                switch (scenario) {
                    case 0 -> when(f.player.hasPermission(StatsMenuController.OTHERS_PERMISSION)).thenReturn(false);
                    case 1 -> f.users.toggleVanish(id);
                    default -> f.bukkit.when(() -> Bukkit.getPlayer(id)).thenReturn(mock(Player.class));
                }
                f.drain();
                verify(f.player).closeInventory();
                assertTrue(f.presented.isEmpty());
            }
        }
    }

    @Test
    void menuBlocksItemTransfersAndOnlyTheCloseButtonRuns() {
        try (var f = new Fixture(mock(EconomyService.class))) {
            f.config.set("fields", List.of("kills"));
            f.run();
            f.click(40, ClickType.SHIFT_LEFT);
            f.click(40, ClickType.NUMBER_KEY);
            f.click(13, ClickType.LEFT);
            assertTrue(f.owner.isEmpty());
            final var drag = mock(InventoryDragEvent.class);
            when(drag.getView()).thenReturn(f.view);
            f.controller.drag(drag);
            verify(drag).setCancelled(true);
            f.click(40, ClickType.LEFT);
            assertEquals(1, f.owner.size());
            f.drain();
            verify(f.player).closeInventory();
        }
    }

    private static final class Fixture implements AutoCloseable {
        private final ConfigurationManager configurations = mock(ConfigurationManager.class);
        private final PlatformScheduler scheduler = mock(PlatformScheduler.class);
        private final MessageService messages = mock(MessageService.class);
        private final Player player = mock(Player.class);
        private final InventoryView view = mock(InventoryView.class);
        private final YamlConfiguration config = new YamlConfiguration();
        private final YamlConfiguration economyConfig = new YamlConfiguration();
        private final Deque<Runnable> owner = new ArrayDeque<>();
        private final Deque<Runnable> subject = new ArrayDeque<>();
        private final Deque<Runnable> worker = new ArrayDeque<>();
        private final List<String> rendered = new ArrayList<>();
        private final List<Inventory> presented = new ArrayList<>();
        private final Map<String, Map<String, ?>> values = new java.util.HashMap<>();
        private final MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class);
        private final MockedStatic<MenuItems> items = mockStatic(MenuItems.class);
        private final MockedStatic<MenuPresentation> presentation = mockStatic(MenuPresentation.class);
        private final UserStateService users = new UserStateService();
        private final StatsMenuController controller;

        private Fixture(final EconomyService economy) {
            final var menu = new YamlConfiguration();
            menu.set("player-head-skin", false);
            when(configurations.file(StatsMenuController.CONFIG_FILE)).thenReturn(config);
            when(configurations.file(StatsMenuController.MENU_FILE)).thenReturn(menu);
            when(configurations.file("modules/economy/config.yml")).thenReturn(economyConfig);
            when(configurations.revision()).thenReturn(1L);
            when(player.isOnline()).thenReturn(true);
            when(player.hasPermission(StatsMenuController.PERMISSION)).thenReturn(true);
            when(player.getName()).thenReturn("Player");
            when(player.getUniqueId()).thenReturn(UUID.randomUUID());
            when(player.getOpenInventory()).thenReturn(view);
            when(view.getTopInventory()).thenReturn(mock(Inventory.class));
            when(messages.menuLegacy(anyString(), anyMap())).thenAnswer(call -> call.getArgument(0));
            presentation.when(() -> MenuPresentation.create(eq(messages), any(InventoryHolder.class), anyInt(),
                    anyString(), anyString())).thenAnswer(call -> {
                final Inventory inventory = mock(Inventory.class);
                when(inventory.getHolder()).thenReturn(call.getArgument(1));
                when(inventory.getSize()).thenReturn(call.getArgument(2));
                return inventory;
            });
            presentation.when(() -> MenuPresentation.currentInventory(messages, player)).thenAnswer(call -> view.getTopInventory());
            presentation.when(() -> MenuPresentation.close(messages, player)).thenAnswer(call -> {
                player.closeInventory();
                return null;
            });
            items.when(() -> MenuItems.configured(any(), anyString(), any(), anyString(), anyList(), any(), anyMap()))
                    .thenAnswer(call -> {
                        final String key = call.getArgument(1);
                        rendered.add(key);
                        values.put(key, call.getArgument(6));
                        return mock(ItemStack.class);
                    });
            presentation.when(() -> MenuPresentation.openReadOnly(eq(messages), eq(player), any(Inventory.class), any()))
                    .thenAnswer(call -> {
                        final Inventory inventory = call.getArgument(2);
                        if (inventory.getSize() == 45) presented.add(inventory);
                        when(view.getTopInventory()).thenReturn(inventory);
                        return view;
                    });
            doAnswer(call -> {
                when(view.getTopInventory()).thenReturn(call.getArgument(0));
                return null;
            }).when(player).openInventory(any(Inventory.class));
            doAnswer(call -> { owner.add(call.getArgument(1)); return null; }).when(scheduler).runEntity(eq(player), any(), any());
            doAnswer(call -> { owner.add(call.getArgument(1)); return null; }).when(scheduler).runLaterEntity(eq(player), any(), any(), eq(1L));
            doAnswer(call -> { worker.add(call.getArgument(0)); return null; }).when(scheduler).runAsync(any(), any());
            controller = new StatsMenuController(configurations, messages, scheduler, economy, users);
        }

        private void run(final String... args) {
            controller.command(context(args));
            drain();
        }

        private CommandContext context(final String... args) {
            return new CommandContext(player, "stats", args, messages);
        }

        private Player target(final String name) {
            final Player target = mock(Player.class);
            final UUID id = UUID.randomUUID();
            when(target.isOnline()).thenReturn(true);
            when(target.getName()).thenReturn(name);
            when(target.getUniqueId()).thenReturn(id);
            bukkit.when(() -> Bukkit.getPlayerExact(name)).thenReturn(target);
            bukkit.when(() -> Bukkit.getPlayer(id)).thenReturn(target);
            when(player.canSee(target)).thenReturn(true);
            doAnswer(call -> { subject.add(call.getArgument(1)); return null; }).when(scheduler).runEntity(eq(target), any(), any());
            return target;
        }

        private void drain() {
            while (!owner.isEmpty()) owner.removeFirst().run();
        }

        private void click(final int index, final ClickType type) {
            final var event = mock(InventoryClickEvent.class);
            when(event.getView()).thenReturn(view);
            when(event.getWhoClicked()).thenReturn(player);
            when(event.getRawSlot()).thenReturn(index);
            when(event.getClick()).thenReturn(type);
            controller.click(event);
            verify(event).setCancelled(true);
        }

        @Override
        public void close() {
            controller.close();
            presentation.close();
            items.close();
            bukkit.close();
        }
    }
}
