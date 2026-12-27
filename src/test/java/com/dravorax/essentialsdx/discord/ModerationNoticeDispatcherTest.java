package com.dravorax.essentialsdx.discord;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import com.dravorax.essentialsdx.moderation.ModerationRepository;
import com.dravorax.essentialsdx.moderation.PunishmentRecord;
import com.dravorax.essentialsdx.moderation.PunishmentType;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ModerationNoticeDispatcherTest {
    @TempDir Path directory;
    private YamlConfiguration config() {
        var config = new YamlConfiguration(); config.set("enabled", true);
        config.set("webhook-url", DiscordSettingsTest.WEBHOOK); config.set("events.punishments", true); return config;
    }
    private ModerationRepository open(FileConfiguration config) {
        var plugin = mock(JavaPlugin.class); when(plugin.getDataFolder()).thenReturn(directory.toFile());
        var scheduler = mock(PlatformScheduler.class);
        doAnswer(call -> { call.<Runnable>getArgument(0).run(); return null; }).when(scheduler).runAsync(any(Runnable.class), any(Runnable.class));
        var repo = new ModerationRepository(plugin, scheduler, "moderation.yml"); repo.load();
        repo.notificationPolicy(() -> ModerationNoticePolicy.read(config));
        repo.add(new PunishmentRecord(UUID.randomUUID(), UUID.randomUUID(), "PrivatePlayer", UUID.randomUUID(), "PrivateStaff",
                PunishmentType.WARN, "PrivateReason", 0, 1, 0, "", "", true, 0, ""));
        return repo;
    }
    @Test void successfulSendIsAcknowledgedOnlyAfterHttpAndContainsNoPrivateDetails() throws Exception {
        var config = config(); var transport = mock(DiscordDeliveryQueue.Transport.class);
        when(transport.post(any(), anyString(), anyInt())).thenReturn(new DiscordDeliveryQueue.Response(200, 0, 0));
        try (var repo = open(config); var dispatcher = new ModerationNoticeDispatcher(repo, () -> config, text -> fail(text), transport, false)) {
            dispatcher.tick();
            assertEquals(1, repo.noticeStatistics().join().delivered());
            assertEquals(0, repo.noticeStatistics().join().queued());
            verify(transport).post(eq(DiscordSettings.read(config).endpoint()), argThat(text -> !text.contains("Private") && text.contains("notice ")), eq(5));
            assertTrue(dispatcher.diagnostics().contains("delivered=1"));
        }
        verify(transport).close();
    }
    @Test void uncertainRequestIsRetainedForRetryAndWarningsNeverPrintExceptionOrCredential() throws Exception {
        var config = config(); var transport = mock(DiscordDeliveryQueue.Transport.class); var warnings = new ArrayList<String>();
        when(transport.post(any(), anyString(), anyInt())).thenThrow(new IOException("PrivateReason " + DiscordSettingsTest.WEBHOOK));
        try (var repo = open(config); var dispatcher = new ModerationNoticeDispatcher(repo, () -> config, warnings::add, transport, false)) {
            dispatcher.tick();
            var stats = repo.noticeStatistics().join(); assertEquals(1, stats.queued()); assertEquals(1, stats.retried());
            assertFalse(warnings.isEmpty());
            assertTrue(warnings.stream().noneMatch(text -> text.contains("PrivateReason") || text.contains(DiscordSettingsTest.WEBHOOK)));
        }
    }
    @Test void rateLimitsAndAuthorizationFailuresReachDurableState() throws Exception {
        var config = config(); var transport = mock(DiscordDeliveryQueue.Transport.class);
        when(transport.post(any(), anyString(), anyInt())).thenReturn(new DiscordDeliveryQueue.Response(429, 45000, 50000));
        try (var repo = open(config); var dispatcher = new ModerationNoticeDispatcher(repo, () -> config, text -> { }, transport, false)) {
            dispatcher.tick();
            assertTrue(repo.claimNotice(ModerationNoticePolicy.read(config), System.currentTimeMillis() + 40000, 1000).join().isEmpty());
            assertEquals(1, repo.noticeStatistics().join().retried());
        }
    }
    @Test void closedDispatcherDoesNotSendAndReloadAfterReservationPreventsOldRouteDelivery() throws Exception {
        var repo = mock(ModerationRepository.class); var config = config();
        var source = new AtomicReference<FileConfiguration>(config);
        var transport = mock(DiscordDeliveryQueue.Transport.class);
        when(repo.claimNotice(any(), anyLong(), anyLong())).thenAnswer(call -> {
            source.set(new YamlConfiguration());
            return CompletableFuture.completedFuture(java.util.Optional.of(new ModerationOutbox.Notice("id", "a".repeat(64), "content", 1, 3)));
        });
        when(repo.noticeStatistics()).thenReturn(CompletableFuture.completedFuture(new ModerationOutbox.Statistics(1, 0, 0, 0, 0)));
        var dispatcher = new ModerationNoticeDispatcher(repo, source::get, text -> fail(text), transport, false);
        dispatcher.tick(); verify(transport, never()).post(any(), any(), anyInt());
        dispatcher.close(); dispatcher.tick(); verify(repo, times(1)).claimNotice(any(), anyLong(), anyLong());
    }
    @Test void policyRequiresBothModuleAndEventConsentAndDoesNotStoreWebhook() {
        var config = config(); var policy = ModerationNoticePolicy.read(config);
        assertTrue(policy.accepts(false)); assertFalse(policy.accepts(true));
        assertFalse(policy.toString().contains(DiscordSettingsTest.WEBHOOK)); assertEquals(64, policy.route().length());
        config.set("enabled", false); assertFalse(ModerationNoticePolicy.read(config).accepts(false));
        config.set("moderation-outbox.capacity", 10001); assertFalse(DiscordSettings.validate(config).isEmpty());
        for (String key : List.of("moderation-outbox.retention-seconds", "moderation-outbox.max-attempts")) {
            var invalid = config(); invalid.set(key, -1); assertFalse(DiscordSettings.validate(invalid).isEmpty());
        }
    }
}
