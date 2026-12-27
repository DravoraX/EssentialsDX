package com.dravorax.essentialsdx.menu;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import com.dravorax.essentialsdx.api.model.StoredLocation;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.moderation.*;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import com.dravorax.essentialsdx.region.RegionProviderRegistry;
import com.dravorax.essentialsdx.teleport.TeleportCoordinator;
import com.dravorax.essentialsdx.user.PlayerProfileRepository;
import com.dravorax.essentialsdx.user.UserStateService;
import java.lang.reflect.*;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.profile.PlayerProfile;
import org.bukkit.profile.PlayerTextures;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

/** Native transfers, owner scheduling, stale confirmations and bounded private prompts. */
@SuppressWarnings({"deprecation", "try"})
class CaseMenuControllerTest {
    @Test void rapidConfirmationSchedulesOnlyOneDurableChange() throws Exception {
        var h = new Harness(); var record = record();
        when(h.repository.updateCase(any(), any(), anyString(), anyString(), anyString(), anyInt())).thenReturn(new CompletableFuture<>());
        try (var menus = h.nativeMenus()) {
            h.review(record, "NOTE", "Reviewed staff note");
            verifyNoInteractions(h.repository);
            for (int i = 0; i < 20; i++) h.click(51, ClickType.LEFT);
            assertEquals(1, h.next.size()); h.runNext();
            verify(h.repository, times(1)).updateCase(record.id(), h.id, "Staff", "NOTE", "Reviewed staff note", record.revision());
        }
    }
    @Test void cancellingReviewOrReadingProposalNeverWrites() throws Exception {
        var h = new Harness(); var record = record();
        when(h.repository.caseById(record.id())).thenReturn(CompletableFuture.completedFuture(Optional.of(record)));
        try (var menus = h.nativeMenus()) {
            h.review(record, "EVIDENCE", "https://example.invalid/" + "x".repeat(700));
            h.click(22, ClickType.LEFT); h.runNext(); verifyNoInteractions(h.repository);
            assertTrue(h.actions().containsKey(53), "Complete proposal has multiple reader pages");
            h.click(48, ClickType.LEFT); h.runNext(); h.click(47, ClickType.LEFT); h.runNext(); h.drainOwner();
            verify(h.repository, never()).updateCase(any(), any(), anyString(), anyString(), anyString(), anyInt());
        }
    }
    @Test void shortcutsOutsideClicksAndDragsCannotTransferOrActivate() throws Exception {
        var h = new Harness(); var calls = new AtomicInteger(); h.syntheticSession(h.id); h.actions().put(22, p -> calls.incrementAndGet());
        for (ClickType click : ClickType.values()) if (click != ClickType.LEFT) h.click(22, click);
        h.click(-999, ClickType.LEFT); h.click(60, ClickType.LEFT);
        var drag = mock(InventoryDragEvent.class); when(drag.getView()).thenReturn(h.view); h.controller.onDrag(drag);
        verify(drag).setCancelled(true); assertTrue(h.next.isEmpty()); assertEquals(0, calls.get());
    }
    @Test void alreadyCancelledClickDoesNotRunStaffAction() throws Exception {
        var h = new Harness(); h.syntheticSession(h.id); h.actions().put(22, p -> fail("Cancelled click ran"));
        var event = h.event(22, ClickType.LEFT); when(event.isCancelled()).thenReturn(true); h.controller.onClick(event);
        verify(event).setCancelled(true); assertTrue(h.next.isEmpty());
    }
    @Test void differentViewerCannotActivateOwnedSession() throws Exception {
        var h = new Harness(); h.syntheticSession(UUID.randomUUID()); h.actions().put(22, p -> fail("Wrong viewer ran"));
        h.click(22, ClickType.LEFT); assertTrue(h.next.isEmpty());
    }
    @Test void revocationModuleDisableViewChangeOrQuitBlocksDelayedAction() throws Exception {
        for (int scenario = 0; scenario < 4; scenario++) {
            var h = new Harness(); h.syntheticSession(h.id); var calls = new AtomicInteger(); h.actions().put(22, p -> calls.incrementAndGet());
            h.click(22, ClickType.LEFT);
            switch (scenario) {
                case 0 -> when(h.player.hasPermission("essentialsdx.command.cases")).thenReturn(false);
                case 1 -> h.config.set("enabled", false);
                case 2 -> h.top = mock(Inventory.class);
                case 3 -> when(h.player.isOnline()).thenReturn(false);
            }
            h.runNext(); assertEquals(0, calls.get());
        }
    }
    @Test void managePermissionOrHiddenActionRevocationBeforeConfirmBlocksWrite() throws Exception {
        for (boolean permission : List.of(true, false)) {
            var h = new Harness(); try (var menus = h.nativeMenus()) {
                h.review(record(), "NOTE", "Reviewed note"); h.click(51, ClickType.LEFT);
                if (permission) when(h.player.hasPermission("essentialsdx.cases.manage")).thenReturn(false);
                else h.config.set("actions.note", false);
                h.runNext(); verifyNoInteractions(h.repository);
            }
        }
    }
    @Test void closingLoadingViewOrRevokingPermissionNeverReopensFromSqlCallback() throws Exception {
        for (boolean revoke : List.of(true, false)) {
            var h = new Harness(); var future = new CompletableFuture<CasePage<CaseRecord>>();
            when(h.repository.casePage("OPEN", 0, 9)).thenReturn(future);
            try (var menus = h.nativeMenus()) {
                h.controller.open(h.player); verify(h.player, times(1)).openInventory(any(Inventory.class));
                if (revoke) when(h.player.hasPermission("essentialsdx.command.cases")).thenReturn(false); else h.top = mock(Inventory.class);
                future.complete(new CasePage<>(List.of(record()), 1, 0, 9)); h.drainOwner();
                verify(h.player, times(1)).openInventory(any(Inventory.class));
            }
        }
    }
    @Test void asyncChatCapturesOnlyIdentityAndTextUntilOwnerRunsReview() throws Exception {
        var h = new Harness(); try (var menus = h.nativeMenus()) {
            h.prompt(record(), "EVIDENCE"); clearInvocations(h.player);
            var event = h.chat("https://example.invalid/evidence"); h.controller.onChat(event);
            verify(event).setCancelled(true); verifyNoInteractions(h.player); verifyNoInteractions(h.repository);
            h.drainOwner(); verify(h.player).openInventory(any(Inventory.class));
            verify(h.repository, never()).updateCase(any(), any(), anyString(), anyString(), anyString(), anyInt());
            assertEquals(0, h.promptCount());
        }
    }
    @Test void quitNewNavigationCancelInvalidInputAndExpiryReleasePromptWithoutWriting() throws Exception {
        for (int scenario = 0; scenario < 6; scenario++) {
            var h = new Harness(); try (var menus = h.nativeMenus()) {
                h.prompt(record(), "CLOSE");
                var event = h.chat(scenario == 2 ? "cancel" : scenario == 3 ? "bad" : scenario == 4 ? "bad\u0000control" : "Reviewed closure");
                h.controller.onChat(event);
                if (scenario == 0) h.controller.onQuit(new PlayerQuitEvent(h.player, ""));
                if (scenario == 1) { h.config.set("enabled", false); h.controller.open(h.player); }
                if (scenario == 5) h.timeout.removeFirst().run();
                h.drainOwner(); assertEquals(0, h.promptCount());
                verify(h.player, never()).openInventory(any(Inventory.class)); verifyNoInteractions(h.repository);
                h.timeout.forEach(Runnable::run); assertEquals(64, h.inputPermits());
            }
        }
    }
    @Test void duplicateAsyncReplyDoesNotQueueMultipleReviews() throws Exception {
        var h = new Harness(); try (var menus = h.nativeMenus()) {
            h.prompt(record(), "NOTE"); h.controller.onChat(h.chat("First private note")); h.controller.onChat(h.chat("Duplicate note"));
            assertEquals(1, h.owner.size()); h.drainOwner(); verify(h.player, times(1)).openInventory(any(Inventory.class));
            assertEquals(64, h.inputPermits()); verifyNoInteractions(h.repository);
        }
    }
    @Test void rejectedOwnerDispatchDoesNotLeakInputSlot() throws Exception {
        var h = new Harness(); h.prompt(record(), "NOTE");
        doThrow(new IllegalStateException("Scheduler closed")).when(h.scheduler).runEntity(eq(h.player), any(), any());
        h.controller.onChat(h.chat("Private note")); assertEquals(0, h.promptCount()); assertEquals(64, h.inputPermits());
        verifyNoInteractions(h.repository);
    }
    @Test void closeDropsInputReferencesAndDisablesDesk() throws Exception {
        var h = new Harness(); h.prompt(record(), "NOTE"); assertEquals(1, h.promptCount());
        h.controller.close(); assertEquals(0, h.promptCount()); assertFalse(h.controller.enabled());
        var event = h.chat("No longer private input"); h.controller.onChat(event); verify(event, never()).setCancelled(true);
    }
    @Test void pendingSqlReadsAreBoundedPerActorAndGloballyAndReleaseAfterCompletion() throws Exception {
        var h = new Harness(); var future = new CompletableFuture<CasePage<CaseRecord>>();
        when(h.repository.casePage("OPEN", 0, 9)).thenReturn(future);
        try (var menus = h.nativeMenus()) {
            h.controller.open(h.player); h.controller.open(h.player);
            for (int i = 0; i < 64; i++) {
                var viewer = mock(Player.class); when(viewer.getUniqueId()).thenReturn(UUID.randomUUID()); when(viewer.isOnline()).thenReturn(true);
                when(viewer.hasPermission(anyString())).thenReturn(true); h.controller.open(viewer);
            }
            verify(h.repository, times(64)).casePage("OPEN", 0, 9);
            future.complete(new CasePage<>(List.of(), 0, 0, 9));
            h.controller.open(h.player); verify(h.repository, times(65)).casePage("OPEN", 0, 9);
        }
    }
    @Test void controllerShutdownCannotReopenViewFromPendingSqlCompletion() throws Exception {
        var h = new Harness(); var future = new CompletableFuture<CasePage<CaseRecord>>();
        when(h.repository.casePage("OPEN", 0, 9)).thenReturn(future);
        try (var menus = h.nativeMenus()) {
            h.controller.open(h.player); h.controller.close();
            future.complete(new CasePage<>(List.of(record()), 1, 0, 9)); h.drainOwner();
            verify(h.player, times(1)).openInventory(any(Inventory.class));
            verify(h.player).closeInventory();
        }
    }
    @Test void resizedReloadDuringSqlReadKeepsOneConsistentLayoutUntilNextView() throws Exception {
        var h = new Harness(); h.config.set("content-slots", List.of(50));
        var future = new CompletableFuture<CasePage<CaseRecord>>(); when(h.repository.casePage("OPEN", 0, 1)).thenReturn(future);
        try (var menus = h.nativeMenus()) {
            h.controller.open(h.player);
            var replacement = new YamlConfiguration(); replacement.set("size", 36); replacement.set("content-slots", List.of(10));
            when(h.configs.file(CaseMenuController.FILE)).thenReturn(replacement);
            future.complete(new CasePage<>(List.of(record()), 1, 0, 1)); h.drainOwner();
            assertEquals(54, h.top.getSize()); verify(h.top).setItem(eq(50), any()); // sparse backdrop: only the case card
            assertTrue(h.actions().keySet().stream().allMatch(slot -> slot >= 0 && slot < 54));
            when(h.repository.casePage("OPEN", 0, 1)).thenReturn(new CompletableFuture<>());
            h.controller.open(h.player); assertEquals(36, h.top.getSize(), "Next view uses the newly published layout");
        }
    }
    @Test void collidingAndShrunkenReviewControlsKeepCloseAndConfirmSeparate() throws Exception {
        for (int size : List.of(36, 45, 54)) {
            var h = new Harness(); h.config.set("size", size);
            for (String key : List.of("close", "confirm", "cancel", "review")) h.config.set(key + "-slot", 49);
            try (var menus = h.nativeMenus()) {
                h.review(record(), "NOTE", "Collision review"); assertEquals(4, h.actions().size());
                assertTrue(h.actions().keySet().stream().allMatch(slot -> slot >= 0 && slot < size));
                verifyNoInteractions(h.repository);
            }
        }
    }
    @Test void wrappingPreservesLongUrlsAndSurrogatePairsAcrossEveryReaderPage() {
        for (String text : List.of("https://example.invalid/" + "x".repeat(1990), "🛡".repeat(900), "<click:run_command:'/op bad'> literal text")) {
            var lines = CaseMenuController.wrapped(text);
            assertEquals(text.replaceAll("\\s+", ""), String.join("", lines).replaceAll("\\s+", ""));
            for (String line : lines) { assertTrue(line.length() <= 43); assertFalse(Character.isHighSurrogate(line.charAt(line.length() - 1))); }
        }
        assertEquals(List.of("Not supplied"), CaseMenuController.wrapped("  "));
    }
    @Test void reportUsesTargetHeadAndOnlyCopiesAnAvailableSkinOnItsOwner() throws Exception {
        var h = new Harness(); var record = record();
        try (var menus = h.nativeMenus()) {
            Player target = h.onlineSubject(record);
            var profile = mock(PlayerProfile.class); var skin = mock(PlayerTextures.class);
            when(target.getPlayerProfile()).thenReturn(profile); when(profile.clone()).thenReturn(profile);
            when(profile.getTextures()).thenReturn(skin);
            when(skin.getSkin()).thenReturn(java.net.URI.create("https://textures.minecraft.net/texture/" + "a".repeat(64)).toURL());
            when(h.profiles.find(record.targetId())).thenReturn(Optional.of(
                    new PlayerProfileRepository.Profile(record.targetId(), "ReportedPlayer", 1L, 1L, 0L, null)));

            h.inbox(record);
            ItemStack head = h.top.getItem(11);
            verify(head).setType(Material.PLAYER_HEAD);
            verify(target, never()).getPlayerProfile();
            var meta = (SkullMeta) head.getItemMeta();
            verify(meta, never()).setOwnerProfile(any());
            h.targetOwner.removeFirst().run();
            verify(meta, never()).setOwnerProfile(any());
            h.drainOwner();
            verify(meta).setOwnerProfile(profile);
            verify(h.messages, atLeastOnce()).menuLegacy(anyString(), argThat(values -> "ReportedPlayer".equals(values.get("subject_name"))));
        }
    }
    @Test void rightClickReadsTheReportWithoutVisitingEvenWithTeleportPermission() throws Exception {
        var h = new Harness(); var record = record(); h.config.set("player-heads", false);
        try (var menus = h.nativeMenus()) {
            h.onlineSubject(record);
            when(h.repository.caseById(record.id())).thenReturn(CompletableFuture.completedFuture(Optional.of(record)));
            h.inbox(record); h.click(11, ClickType.RIGHT); h.runNext(); h.drainOwner();
            verify(h.repository).caseById(record.id());
            verifyNoInteractions(h.teleports);
            assertTrue(h.targetOwner.isEmpty());
        }
    }
    @Test void leftClickVisitsOnlyOnceAndFinalGuardRejectsChangedVisibilityOrAccess() throws Exception {
        var h = new Harness(); var record = record(); h.config.set("player-heads", false);
        try (var menus = h.nativeMenus()) {
            Player target = h.onlineSubject(record);
            when(h.teleports.requestImmediateLocal(eq(h.player), any(), eq("case-visit"), any()))
                    .thenReturn(new CompletableFuture<>());
            h.inbox(record);
            for (int i = 0; i < 8; i++) h.click(11, ClickType.LEFT);
            assertEquals(1, h.next.size()); h.runNext();
            verify(target, never()).getLocation();
            h.targetOwner.removeFirst().run();
            verifyNoInteractions(h.teleports);
            h.drainOwner();
            var guard = org.mockito.ArgumentCaptor.forClass(BooleanSupplier.class);
            verify(h.teleports).requestImmediateLocal(eq(h.player), eq(new StoredLocation("world", 20, 68, -50, 0, 0, "local", null)),
                    eq("case-visit"), guard.capture());
            assertTrue(guard.getValue().getAsBoolean());
            when(h.player.hasPermission(CaseMenuController.VISIT_PERMISSION)).thenReturn(false);
            assertFalse(guard.getValue().getAsBoolean());
            when(h.player.hasPermission(CaseMenuController.VISIT_PERMISSION)).thenReturn(true);
            when(h.player.hasPermission("essentialsdx.vanish.see")).thenReturn(false);
            when(h.users.vanishProtected(record.targetId())).thenReturn(true);
            assertFalse(guard.getValue().getAsBoolean());
            when(h.users.vanishProtected(record.targetId())).thenReturn(false);
            var replacement = mock(Player.class);
            h.bukkit.when(() -> Bukkit.getPlayer(record.targetId())).thenReturn(replacement);
            assertFalse(guard.getValue().getAsBoolean(), "A reconnect with the same UUID invalidates this captured position");
        }
    }
    @Test void missingVisitPermissionOrAnUnavailableTargetStillOpensDetails() throws Exception {
        for (boolean permitted : List.of(false, true)) {
            var h = new Harness(); var record = record(); h.config.set("player-heads", false);
            when(h.player.hasPermission(CaseMenuController.VISIT_PERMISSION)).thenReturn(permitted);
            when(h.repository.caseById(record.id())).thenReturn(CompletableFuture.completedFuture(Optional.of(record)));
            try (var menus = h.nativeMenus()) {
                if (!permitted) h.onlineSubject(record);
                h.inbox(record); h.click(11, ClickType.LEFT); h.runNext(); h.drainOwner();
                verify(h.repository).caseById(record.id());
                verifyNoInteractions(h.teleports);
                assertTrue(h.targetOwner.isEmpty());
            }
        }
    }
    @Test void regionalInventoryEditSuggestsACommandWithNoPublicChatInput() throws Exception {
        var h = new Harness(true);
        var record = record();
        try (var menus = h.nativeMenus()) {
            h.regionalDetail(record);
            h.click(30, ClickType.LEFT);
            h.runNext();
            String command = "/cases evidence " + record.id();
            verify(h.messages).sendRaw(eq(h.player), contains("<click:suggest_command:'" + command + " '>"),
                    argThat(values -> command.equals(values.get("command"))));
            assertEquals(0, h.promptCount());
            var chat = h.chat("ordinary chat");
            h.controller.onChat(chat);
            verify(chat, never()).setCancelled(true);
            verify(h.regional, never()).update(any(), any(), anyString(), anyString(), anyInt());
        }
    }

    @Test void regionalDialogInputRequiresASeparateConfirmedCaseRevision() throws Exception {
        var h = new Harness(true);
        var record = record();
        var text = new AtomicReference<Consumer<String>>();
        when(h.regional.update(any(), any(), anyString(), anyString(), anyInt())).thenReturn(new CompletableFuture<>());
        try (var menus = h.nativeMenus(); var renderer = mockStatic(MenuPresentation.class, invocation -> {
            if (!invocation.getMethod().getName().equals("prompt")) return invocation.callRealMethod();
            assertEquals(2000, invocation.<Integer>getArgument(5));
            text.set(invocation.getArgument(6));
            return true;
        })) {
            h.regionalDetail(record);
            h.click(30, ClickType.LEFT);
            h.runNext();
            assertNotNull(text.get());
            assertEquals(0, h.promptCount());
            // Back restores the same detail screen; the action must be selectable again.
            h.click(30, ClickType.LEFT);
            h.runNext();
            text.get().accept(" private evidence reference ");
            verify(h.regional, never()).update(any(), any(), anyString(), anyString(), anyInt());
            h.click(51, ClickType.LEFT);
            h.runNext();
            verify(h.regional).update(argThat(actor -> h.id.equals(actor.id()) && actor.current().getAsBoolean()),
                    eq(record.id()), eq("EVIDENCE"), eq("private evidence reference"), eq(record.revision()));
        }
    }

    @Test void regionalDialogInputCannotOpenARevisionReviewAfterItsWorkerSessionChanges() throws Exception {
        var h = new Harness(true);
        var record = record();
        var text = new AtomicReference<Consumer<String>>();
        try (var menus = h.nativeMenus(); var renderer = mockStatic(MenuPresentation.class, invocation -> {
            if (!invocation.getMethod().getName().equals("prompt")) return invocation.callRealMethod();
            text.set(invocation.getArgument(6));
            return true;
        })) {
            h.regionalDetail(record);
            h.click(30, ClickType.LEFT);
            h.runNext();
            var detail = h.top;
            assertNotNull(text.get());
            h.controller.retire(h.id);
            when(h.regional.activeSession(h.id)).thenReturn(new Object());
            text.get().accept("late evidence on the previous worker");
            assertSame(detail, h.top);
            assertEquals(0, h.promptCount());
            verify(h.regional, never()).update(any(), any(), anyString(), anyString(), anyInt());
        }
    }

    private static CaseRecord record() { return new CaseRecord(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "Reporter", "Possible repeated spam", "OPEN", "", "", "", 1, 1, 7); }
    private static final class Harness {
        final UUID id = UUID.randomUUID(); final Player player = mock(Player.class);
        final ConfigurationManager configs = mock(ConfigurationManager.class); final ModerationRepository repository = mock(ModerationRepository.class);
        final PlatformScheduler scheduler = mock(PlatformScheduler.class); final MessageService messages = mock(MessageService.class);
        final TeleportCoordinator teleports = mock(TeleportCoordinator.class);
        final UserStateService users = mock(UserStateService.class); final PlayerProfileRepository profiles = mock(PlayerProfileRepository.class);
        final YamlConfiguration config = new YamlConfiguration(); final InventoryView view = mock(InventoryView.class);
        Inventory top; MockedStatic<Bukkit> bukkit;
        // Location keeps a weak reference. A real server keeps the loaded world alive.
        final World subjectWorld = mock(World.class);
        final ArrayDeque<Runnable> next = new ArrayDeque<>(), owner = new ArrayDeque<>(), timeout = new ArrayDeque<>(), targetOwner = new ArrayDeque<>();
        final CaseMenuController.RegionalBackend regional = mock(CaseMenuController.RegionalBackend.class);
        final CaseMenuController controller;
        Harness() { this(false); }
        Harness(boolean onWorker) {
            controller = onWorker ? new CaseMenuController(configs, scheduler, messages, users, regional)
                    : new CaseMenuController(configs, repository, scheduler, messages, teleports,
                            new RegionProviderRegistry(), users, profiles);
            when(regional.activeSession(id)).thenReturn(new Object());
            when(regional.owns(id)).thenReturn(true);
            config.set("content-slots", List.of(11, 13, 15, 20, 22, 24, 29, 31, 33)); when(configs.file(anyString())).thenReturn(config);
            when(player.getUniqueId()).thenReturn(id); when(player.getName()).thenReturn("Staff"); when(player.isOnline()).thenReturn(true);
            when(player.hasPermission(anyString())).thenReturn(true); when(player.getOpenInventory()).thenReturn(view); when(view.getTopInventory()).thenAnswer(c -> top);
            doAnswer(c -> { top = c.getArgument(0); return view; }).when(player).openInventory(any(Inventory.class));
            doAnswer(c -> { owner.add(c.getArgument(1)); return null; }).when(scheduler).runEntity(eq(player), any(), any());
            doAnswer(c -> { next.add(c.getArgument(1)); return null; }).when(scheduler).runLaterEntity(eq(player), any(), any(), eq(1L));
            doAnswer(c -> { timeout.add(c.getArgument(1)); return null; }).when(scheduler).runLaterEntity(eq(player), any(), any(), eq(1200L));
            when(messages.menuLegacy(anyString(), anyMap())).thenAnswer(c -> c.getArgument(0));
        }
        void syntheticSession(UUID ownerId) throws Exception {
            Class<?> type = nested("Session");
            var constructor = type.getDeclaredConstructor(nested("Admission"), nested("Layout"));
            constructor.setAccessible(true);
            Object session = constructor.newInstance(admission(ownerId), null);
            top = mock(Inventory.class); when(top.getSize()).thenReturn(54); when(top.getHolder()).thenReturn((InventoryHolder) session);
            var field = type.getDeclaredField("inventory"); field.setAccessible(true); field.set(session, top);
        }
        @SuppressWarnings("unchecked") Map<Integer, Consumer<Player>> actions() throws Exception {
            var field = top.getHolder().getClass().getDeclaredField("actions"); field.setAccessible(true); return (Map<Integer, Consumer<Player>>) field.get(top.getHolder());
        }
        InventoryClickEvent event(int slot, ClickType click) { var event = mock(InventoryClickEvent.class); when(event.getView()).thenReturn(view); when(event.getWhoClicked()).thenReturn(player); when(event.getRawSlot()).thenReturn(slot); when(event.getClick()).thenReturn(click); return event; }
        void click(int slot, ClickType click) { var event = event(slot, click); controller.onClick(event); verify(event).setCancelled(true); }
        void runNext() { assertFalse(next.isEmpty()); next.removeFirst().run(); }
        void drainOwner() { while (!owner.isEmpty()) owner.removeFirst().run(); }
        void inbox(CaseRecord record) {
            when(repository.casePage("OPEN", 0, 9)).thenReturn(CompletableFuture.completedFuture(new CasePage<>(List.of(record), 1, 0, 9)));
            controller.open(player); drainOwner();
        }
        void regionalDetail(CaseRecord record) {
            var named = new CaseMenuController.NamedCase(record, "ReportedPlayer");
            when(regional.page(any(), eq("OPEN"), eq(0), eq(9)))
                    .thenReturn(CompletableFuture.completedFuture(new CasePage<>(List.of(named), 1, 0, 9)));
            when(regional.find(any(), eq(record.id()))).thenReturn(CompletableFuture.completedFuture(Optional.of(named)));
            controller.open(player);
            drainOwner();
            click(11, ClickType.RIGHT);
            runNext();
            drainOwner();
        }
        Player onlineSubject(CaseRecord record) {
            var target = mock(Player.class); when(subjectWorld.getName()).thenReturn("world");
            when(target.isOnline()).thenReturn(true);
            when(target.getLocation()).thenReturn(new Location(subjectWorld, 20, 68, -50));
            when(player.canSee(target)).thenReturn(true);
            bukkit.when(() -> Bukkit.getPlayer(record.targetId())).thenReturn(target);
            doAnswer(c -> { targetOwner.add(c.getArgument(1)); return null; }).when(scheduler).runEntity(eq(target), any(), any());
            return target;
        }
        private static Class<?> nested(String name) throws ClassNotFoundException {
            return Class.forName(CaseMenuController.class.getName() + "$" + name);
        }
        private static Object admission(UUID owner) throws Exception {
            var constructor = nested("Admission").getDeclaredConstructor(UUID.class, Object.class, long.class);
            constructor.setAccessible(true);
            return constructor.newInstance(owner, null, 0);
        }
        void review(CaseRecord record, String action, String text) throws Exception {
            invoke("review", new Class<?>[]{Player.class, CaseRecord.class, String.class, String.class, String.class, int.class, nested("Admission")},
                    player, record, action, text, "OPEN", 0, admission(id));
        }
        void prompt(CaseRecord record, String action) throws Exception {
            invoke("prompt", new Class<?>[]{Player.class, CaseRecord.class, String.class, String.class, int.class, nested("Admission")},
                    player, record, action, "OPEN", 0, admission(id));
        }
        void invoke(String name, Class<?>[] types, Object... arguments) throws Exception {
            var method = CaseMenuController.class.getDeclaredMethod(name, types);
            method.setAccessible(true);
            method.invoke(controller, arguments);
        }
        AsyncPlayerChatEvent chat(String text) { var event = mock(AsyncPlayerChatEvent.class); when(event.getPlayer()).thenReturn(player); when(event.getMessage()).thenReturn(text); return event; }
        int promptCount() throws Exception { var field = CaseMenuController.class.getDeclaredField("prompts"); field.setAccessible(true); return ((Map<?, ?>) field.get(controller)).size(); }
        int inputPermits() throws Exception { var field = CaseMenuController.class.getDeclaredField("inputs"); field.setAccessible(true); return ((java.util.concurrent.Semaphore) field.get(controller)).availablePermits(); }
        AutoCloseable nativeMenus() {
            bukkit = mockStatic(Bukkit.class); var icons = mockStatic(MenuItems.class);
            bukkit.when(() -> Bukkit.getPlayer(id)).thenReturn(player);
            bukkit.when(() -> Bukkit.createInventory(any(InventoryHolder.class), anyInt(), anyString())).thenAnswer(c -> {
                var items = new HashMap<Integer, ItemStack>();
                var inventory = mock(Inventory.class); when(inventory.getHolder()).thenReturn(c.getArgument(0)); when(inventory.getSize()).thenReturn(c.getArgument(1));
                doAnswer(set -> { items.put(set.getArgument(0), set.getArgument(1)); return null; }).when(inventory).setItem(anyInt(), any());
                when(inventory.getItem(anyInt())).thenAnswer(get -> items.get(get.getArgument(0)));
                return inventory;
            });
            icons.when(() -> MenuItems.configured(any(), anyString(), any(), anyString(), anyList(), eq(messages), anyMap())).thenAnswer(c -> {
                var item = mock(ItemStack.class); when(item.getItemMeta()).thenReturn(mock(SkullMeta.class)); return item;
            });
            return () -> { icons.close(); bukkit.close(); };
        }
    }
}
