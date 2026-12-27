package com.dravorax.essentialsdx.moderation;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.PluginManager;
import org.junit.jupiter.api.Test;

class PunishmentServiceTest {
    @Test void authorityQueriesUseTheirOwnersAndSuccessWaitsForCommit() {
        try (var bukkit = mockStatic(Bukkit.class)) {
            var manager = mock(PluginManager.class); bukkit.when(Bukkit::getPluginManager).thenReturn(manager);
            var scheduler = mock(PlatformScheduler.class); var repository = mock(ModerationRepository.class);
            var configs = mock(ConfigurationManager.class); var messages = mock(MessageService.class);
            var config = new YamlConfiguration(); config.set("notify-staff", false);
            when(configs.file(anyString())).thenReturn(config);
            var staff = mock(Player.class); var target = mock(Player.class);
            when(staff.getUniqueId()).thenReturn(UUID.randomUUID()); when(target.getUniqueId()).thenReturn(UUID.randomUUID());
            when(staff.getName()).thenReturn("Staff"); when(target.getName()).thenReturn("Target");
            when(staff.isOnline()).thenReturn(true); when(target.isOnline()).thenReturn(true); when(target.getPlayer()).thenReturn(target);
            var owner = new AtomicReference<Object>();
            when(staff.hasPermission(anyString())).thenAnswer(c -> { assertSame(staff, owner.get()); return true; });
            when(staff.isOp()).thenAnswer(c -> { assertSame(staff, owner.get()); return true; });
            when(target.isOp()).thenAnswer(c -> { assertSame(target, owner.get()); return false; });
            when(target.getAddress()).thenAnswer(c -> { assertSame(target, owner.get()); return null; });
            doAnswer(c -> {
                Object previous = owner.getAndSet(c.getArgument(0));
                try { c.<Runnable>getArgument(1).run(); } finally { owner.set(previous); } return null;
            }).when(scheduler).runEntity(any(), any(Runnable.class), any(Runnable.class));
            doAnswer(c -> { c.<Runnable>getArgument(0).run(); return null; }).when(scheduler).runGlobal(any(Runnable.class));
            var commit = new CompletableFuture<PunishmentRecord>(); var requested = new AtomicReference<PunishmentRecord>();
            when(repository.addDurably(any(), isNull())).thenAnswer(c -> { requested.set(c.getArgument(0)); return commit; });
            var service = new PunishmentService(repository, configs, scheduler, messages);
            var successes = new AtomicInteger();
            service.submit(staff, target, PunishmentType.WARN, Duration.ZERO, "Reason", "", "essentialsdx.command.warn",
                    r -> { assertSame(staff, owner.get()); successes.incrementAndGet(); });
            assertNotNull(requested.get()); assertEquals(0, successes.get());
            verify(messages).sendRaw(staff, "<gray>Saving punishment <white><reference></white>…</gray>",
                    java.util.Map.of("reference", requested.get().id()));
            commit.complete(requested.get()); assertEquals(1, successes.get());
            verify(target).getAddress(); verify(target).isOp();
        }
    }
}
