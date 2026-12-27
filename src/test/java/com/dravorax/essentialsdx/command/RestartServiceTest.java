package com.dravorax.essentialsdx.command;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Logger;
import org.bukkit.Server;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RestartServiceTest {
    @TempDir Path root;

    @Test void requiresExplicitPermissionAndSameSenderConfirmation() {
        var f = new Fixture(); when(f.player.hasPermission(anyString())).thenReturn(false);
        f.command(); f.command("confirm"); assertTrue(f.global.isEmpty());
        when(f.player.hasPermission(anyString())).thenReturn(true);
        f.command();
        f.service.command(new CommandContext(f.console, "restart", new String[]{"confirm"}, f.messages));
        assertTrue(f.global.isEmpty()); f.command("confirm"); assertEquals(1, f.global.size());
    }

    @Test void externalModeRequiresExplicitOwnerAcknowledgement() {
        var f = new Fixture(); f.config.set("restart.external-restart-confirmed", false);
        f.start(); assertTrue(f.timers.isEmpty()); verify(f.server, never()).shutdown();
        verify(f.messages).send(eq(f.player), eq("utility.restart-failed"), anyMap());
        f.config.set("restart.external-restart-confirmed", true);
        f.start(); assertEquals(1, f.timers.size());
    }

    @Test void titleEverySecondUsesEntitySchedulerAndShutdownRunsOnlyOnceAfterFinalTitle() {
        var f = new Fixture(); when(f.scheduler.isFolia()).thenReturn(true);
        f.start();
        for (int second = 2; second >= 0; second--) {
            f.timers.getFirst().run();
            verify(f.player, times(2 - second)).sendTitle(anyString(), anyString(), anyInt(), anyInt(), anyInt());
            f.drain();
            verify(f.messages).legacy("title <seconds>", Map.of("seconds", second));
            verify(f.server, never()).shutdown();
        }
        verify(f.player, times(3)).sendTitle(anyString(), anyString(), eq(0), eq(30), eq(5));
        f.timers.getFirst().run(); f.timers.getFirst().run(); f.drain();
        verify(f.server, times(1)).shutdown(); verify(f.nativeApi, never()).restart();
        assertTrue(f.cancelled.get());
    }

    @Test void nativeModeChecksActiveScriptOffThreadAndCallsNativeRestart() throws Exception {
        var f = new Fixture(); Path script = Files.createFile(root.resolve("start.sh"));
        f.config.set("restart.mode", "NATIVE"); f.serverConfig.set("settings.restart-script", script.toString());
        f.command(); f.command("confirm");
        f.global.remove().run(); assertEquals(1, f.async.size()); assertTrue(f.timers.isEmpty());
        f.drain(); f.finish();
        verify(f.nativeApi).restart(); verify(f.server, never()).shutdown();
    }

    @Test void missingNativeScriptFailsBeforeAnyCountdownAndAllowsRetry() {
        var f = new Fixture(); f.config.set("restart.mode", "NATIVE");
        f.serverConfig.set("settings.restart-script", root.resolve("missing.sh").toString());
        f.start(); assertTrue(f.timers.isEmpty()); verify(f.nativeApi, never()).restart();
        f.config.set("restart.mode", "EXTERNAL"); f.start(); assertEquals(1, f.timers.size());
    }

    @Test void foliaNeverCallsLegacyNativeRestart() {
        var f = new Fixture(); when(f.scheduler.isFolia()).thenReturn(true); f.config.set("restart.mode", "NATIVE");
        f.start(); assertTrue(f.timers.isEmpty()); verifyNoInteractions(f.nativeApi);
        verify(f.server, never()).shutdown();
    }

    @Test void cancelInvalidatesQueuedFeedbackAndOldTimerWithoutAffectingNewRun() {
        var f = new Fixture(); f.start(); Runnable old = f.timers.getFirst(); old.run();
        f.command("cancel"); f.drain(); old.run(); verify(f.player, never()).sendTitle(anyString(), anyString(), anyInt(), anyInt(), anyInt());
        verify(f.server, never()).shutdown();
        f.start(); old.run(); f.finish(); verify(f.server, times(1)).shutdown();
    }

    @Test void failuresReleaseBusyStateInsteadOfPermanentlyLockingRestart() {
        var f = new Fixture(); doThrow(new UnsupportedOperationException("fixture failure")).when(f.server).shutdown();
        f.start(); f.finish(); f.start(); assertEquals(2, f.timers.size());
        verify(f.messages).send(eq(f.player), eq("utility.restart-failed"), anyMap());
    }

    @Test void finalRestartRechecksPermissionOnTheRequestersScheduler() {
        var f = new Fixture(); when(f.scheduler.isFolia()).thenReturn(true);
        f.start();
        for (int i = 0; i < 4; i++) f.timers.getLast().run();
        verify(f.server, never()).shutdown();
        when(f.player.hasPermission("essentialsdx.command.restart")).thenReturn(false);
        f.drain();
        verify(f.server, never()).shutdown();
        verify(f.messages).send(eq(f.player), eq("utility.restart-failed"), anyMap());
    }

    @Test void externalSupervisorAcknowledgementMustStillBeSetAtExecution() {
        var f = new Fixture(); f.start();
        for (int i = 0; i < 4; i++) f.timers.getLast().run();
        f.entity.remove().run();
        while (f.global.isEmpty() && !f.entity.isEmpty()) f.entity.remove().run();
        assertEquals(1, f.global.size());
        f.config.set("restart.external-restart-confirmed", false);
        f.drain();
        verify(f.server, never()).shutdown();
        verify(f.messages).send(eq(f.player), eq("utility.restart-failed"), anyMap());
    }

    @Test void duplicateConfirmationsCreateOnlyOneTimer() {
        var f = new Fixture(); f.command(); f.command("confirm");
        for (int i = 0; i < 30; i++) f.command("confirm");
        f.drain(); assertEquals(1, f.timers.size());
    }

    @Test void permissionRevocationDuringSetupAndDisabledModulePreventShutdown() {
        var f = new Fixture(); f.command(); f.command("confirm");
        when(f.player.hasPermission(anyString())).thenReturn(false); f.drain(); assertTrue(f.timers.isEmpty());
        when(f.player.hasPermission(anyString())).thenReturn(true); f.start();
        f.config.set("commands.restart", false); f.finish(); verify(f.server, never()).shutdown();
    }

    @Test void shutdownOrCancelledPreflightCannotResumeLater() {
        var f = new Fixture(); f.command(); f.command("confirm"); f.service.close(); f.drain();
        assertTrue(f.timers.isEmpty()); verify(f.server, never()).shutdown();
    }

    @Test void schedulerRejectionReleasesRunAndDoesNotStopServer() {
        var f = new Fixture();
        doAnswer(c -> { c.<Runnable>getArgument(3).run(); return (Runnable) () -> {}; })
                .when(f.scheduler).runGlobalAtFixedRate(any(Runnable.class), anyLong(), anyLong(), any(Runnable.class));
        f.start(); f.start();
        verify(f.messages, times(2)).send(eq(f.player), eq("utility.restart-failed"), anyMap());
        verify(f.server, never()).shutdown();
    }

    @Test void feedbackFailureCannotAbortShutdownAndZeroCountdownStillShowsFinalTitle() {
        var f = new Fixture(); f.config.set("restart.countdown-seconds", 0);
        doThrow(new IllegalStateException("disconnected fixture")).when(f.player).sendTitle(anyString(), anyString(), anyInt(), anyInt(), anyInt());
        f.start(); f.timers.getFirst().run(); f.drain(); verify(f.server, never()).shutdown();
        f.timers.getFirst().run(); f.drain(); verify(f.server).shutdown();
    }

    @Test void delayedPlayerOnlySeesMostRecentCountdownUpdate() {
        var f = new Fixture(); f.start();
        f.timers.getFirst().run(); f.timers.getFirst().run(); f.timers.getFirst().run();
        f.drain();
        verify(f.player, times(1)).sendTitle(anyString(), anyString(), anyInt(), anyInt(), anyInt());
        verify(f.server, never()).shutdown();
    }

    @Test void scriptProbeNeverExecutesAndRejectsMissingOrDirectoryPaths() throws Exception {
        assertFalse(RestartService.scriptAvailable("")); assertFalse(RestartService.scriptAvailable(root.toString()));
        assertFalse(RestartService.scriptAvailable(root.resolve("missing.sh").toString()));
        Path file = Files.createFile(root.resolve("valid.sh")); assertTrue(RestartService.scriptAvailable(file + " --argument"));
    }

    static final class Fixture {
        final JavaPlugin plugin = mock(JavaPlugin.class);
        final Server server = mock(Server.class);
        final Server.Spigot nativeApi = mock(Server.Spigot.class);
        final ConsoleCommandSender console = mock(ConsoleCommandSender.class);
        final Player player = mock(Player.class);
        final PlatformScheduler scheduler = mock(PlatformScheduler.class);
        final ConfigurationManager configs = mock(ConfigurationManager.class);
        final MessageService messages = mock(MessageService.class);
        final YamlConfiguration config = new YamlConfiguration(), serverConfig = new YamlConfiguration();
        final Queue<Runnable> global = new ArrayDeque<>(), entity = new ArrayDeque<>(), async = new ArrayDeque<>();
        final List<Runnable> timers = new ArrayList<>(); final AtomicBoolean cancelled = new AtomicBoolean();
        final RestartService service;
        Fixture() {
            when(plugin.getServer()).thenReturn(server); when(plugin.getLogger()).thenReturn(Logger.getAnonymousLogger());
            when(server.spigot()).thenReturn(nativeApi); when(nativeApi.getConfig()).thenReturn(serverConfig);
            doReturn(List.of(player)).when(server).getOnlinePlayers(); when(server.getConsoleSender()).thenReturn(console);
            when(console.hasPermission(anyString())).thenReturn(true); when(console.getName()).thenReturn("CONSOLE");
            when(player.getUniqueId()).thenReturn(UUID.randomUUID()); when(player.hasPermission(anyString())).thenReturn(true);
            when(player.isOnline()).thenReturn(true);
            when(configs.file(anyString())).thenReturn(config);
            config.set("restart.mode", "EXTERNAL"); config.set("restart.external-restart-confirmed", true);
            config.set("restart.countdown-seconds", 2);
            config.set("restart.title.title", "title <seconds>"); config.set("restart.title.final-title", "title <seconds>");
            when(messages.legacy(anyString(), anyMap())).thenAnswer(c -> c.<String>getArgument(0));
            doAnswer(c -> { global.add(c.getArgument(0)); return null; }).when(scheduler).runGlobal(any(Runnable.class), any(Runnable.class));
            doAnswer(c -> { async.add(c.getArgument(0)); return null; }).when(scheduler).runAsync(any(Runnable.class), any(Runnable.class));
            doAnswer(c -> { entity.add(c.getArgument(1)); return null; }).when(scheduler).runEntity(eq(player), any(Runnable.class), any(Runnable.class));
            when(scheduler.runGlobalAtFixedRate(any(Runnable.class), anyLong(), anyLong(), any(Runnable.class)))
                    .thenAnswer(c -> { timers.add(c.getArgument(0)); return (Runnable) () -> cancelled.set(true); });
            service = new RestartService(plugin, configs, scheduler, messages);
        }
        void command(String... args) { service.command(new CommandContext(player, "restart", args, messages)); }
        void start() { command(); command("confirm"); drain(); }
        void finish() { for (int i = 0; i < 4; i++) { timers.getLast().run(); drain(); } }
        void drain() {
            for (int i = 0; i < 100 && (!global.isEmpty() || !async.isEmpty() || !entity.isEmpty()); i++) {
                if (!global.isEmpty()) global.remove().run();
                if (!async.isEmpty()) async.remove().run();
                if (!entity.isEmpty()) entity.remove().run();
            }
            assertTrue(global.isEmpty() && async.isEmpty() && entity.isEmpty());
        }
    }
}
