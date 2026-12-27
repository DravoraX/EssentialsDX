package com.dravorax.essentialsdx.moderation;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.PluginManager;
import org.junit.jupiter.api.Test;

class HistoryClearServiceTest {
    static class Fixture implements AutoCloseable {
        final org.mockito.MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class);
        final ModerationRepository repository = mock(ModerationRepository.class);
        final ConfigurationManager configs = mock(ConfigurationManager.class);
        final MessageService messages = mock(MessageService.class);
        final Player staff = mock(Player.class), target = mock(Player.class);
        final YamlConfiguration config = new YamlConfiguration();
        final AtomicReference<Object> owner = new AtomicReference<>();
        final Set<String> denied = new HashSet<>();
        final CompletableFuture<Integer> commit = new CompletableFuture<>();
        final PunishmentService service;
        Fixture() {
            bukkit.when(Bukkit::getPluginManager).thenReturn(mock(PluginManager.class));
            when(configs.file(anyString())).thenReturn(config);
            when(staff.getUniqueId()).thenReturn(UUID.randomUUID()); when(target.getUniqueId()).thenReturn(UUID.randomUUID());
            when(staff.getName()).thenReturn("Owner"); when(target.getName()).thenReturn("Target");
            when(staff.isOnline()).thenReturn(true); when(target.isOnline()).thenReturn(true); when(target.getPlayer()).thenReturn(target);
            when(staff.hasPermission(anyString())).thenAnswer(call -> { assertSame(staff, owner.get()); return !denied.contains(call.getArgument(0)); });
            when(staff.isOp()).thenAnswer(call -> { assertSame(staff, owner.get()); return true; });
            when(target.isOp()).thenAnswer(call -> { assertSame(target, owner.get()); return false; });
            when(target.getAddress()).thenAnswer(call -> { assertSame(target, owner.get()); return null; });
            var scheduler = mock(PlatformScheduler.class);
            doAnswer(call -> {
                Object previous = owner.getAndSet(call.getArgument(0));
                try { call.<Runnable>getArgument(1).run(); } finally { owner.set(previous); } return null;
            }).when(scheduler).runEntity(any(), any(Runnable.class), any(Runnable.class));
            var record = new PunishmentRecord(UUID.randomUUID(), target.getUniqueId(), "Target", staff.getUniqueId(), "Owner",
                    PunishmentType.WARN, "Reason", 0, 1, 0, "", "", false, 0, "");
            when(repository.visibleHistory(target.getUniqueId())).thenReturn(List.of(record));
            when(repository.archiveDurably(any(), anyList(), any(), any(), anyString(), anyString(), anySet())).thenReturn(commit);
            service = new PunishmentService(repository, configs, scheduler, messages);
        }
        String review() {
            service.clearHistory(staff, target, "Reviewed appeal", null);
            org.mockito.ArgumentCaptor<Map<String, ?>> values = org.mockito.ArgumentCaptor.captor();
            verify(messages).send(eq(staff), eq("moderation.archive-review"), values.capture());
            return values.getValue().get("token").toString();
        }
        void notSaved() { verify(repository, never()).archiveDurably(any(), anyList(), any(), any(), anyString(), anyString(), anySet()); }
        @Override public void close() { bukkit.close(); }
    }
    @Test void confirmationWaitsForCommitAndUsesOwnerThreads() {
        try (var f = new Fixture()) {
            String token = f.review(); f.notSaved();
            f.service.clearHistory(f.staff, f.target, "ignored at confirmation", token);
            verify(f.messages, never()).send(eq(f.staff), eq("moderation.archive-saved"), anyMap());
            f.commit.complete(1);
            verify(f.messages).send(eq(f.staff), eq("moderation.archive-saved"), anyMap());
            f.service.clearHistory(f.staff, f.target, "ignored", token);
            verify(f.repository, times(1)).archiveDurably(any(), anyList(), any(), any(), eq("Owner"), eq("Reviewed appeal"), anySet());
        }
    }
    @Test void permissionRemovedDuringReviewPreventsWrite() {
        try (var f = new Fixture()) {
            String token = f.review(); f.denied.add("essentialsdx.punish.action.archive");
            f.service.clearHistory(f.staff, f.target, "ignored", token); f.notSaved();
        }
    }
    @Test void configurationRevisionAndDisabledCommandInvalidateReview() {
        try (var f = new Fixture()) {
            String token = f.review(); when(f.configs.revision()).thenReturn(2L);
            f.service.clearHistory(f.staff, f.target, "ignored", token); f.notSaved();
            f.config.set("commands.clearhistory", false);
            f.service.clearHistory(f.staff, f.target, "Reason", null); f.notSaved();
        }
    }
    @Test void protectedRankAndSelfCannotArchive() {
        try (var f = new Fixture()) {
            doReturn(true).when(f.target).isOp();
            f.service.clearHistory(f.staff, f.target, "Reason", null); f.notSaved();
            verify(f.messages).send(eq(f.staff), eq("moderation.denied"), eq(Map.of("problem", "Target rank is protected.")));
            doReturn(false).when(f.target).isOp();
            UUID self = f.staff.getUniqueId(); when(f.target.getUniqueId()).thenReturn(self);
            f.service.clearHistory(f.staff, f.target, "Reason", null); f.notSaved();
            verify(f.messages).send(eq(f.staff), eq("moderation.denied"), eq(Map.of("problem", "You cannot archive your own history.")));
        }
    }
}
