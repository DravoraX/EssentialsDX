package com.dravorax.essentialsdx.command;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

@SuppressWarnings({"deprecation", "try"}) // Exercise the guarded legacy Bukkit lookup adapter.
final class OfflinePlayerLookupTest {
    private final PlatformScheduler scheduler = mock(PlatformScheduler.class);
    private final ConfigurationManager configuration = mock(ConfigurationManager.class);
    private final MessageService messages = mock(MessageService.class);
    private final Player sender = mock(Player.class);
    private final CommandContext context = new CommandContext(sender, "pay", new String[]{"Target", "10"}, messages);

    OfflinePlayerLookupTest() {
        when(sender.getUniqueId()).thenReturn(UUID.randomUUID());
        when(sender.isOnline()).thenReturn(true);
        when(sender.hasPermission(anyString())).thenReturn(true);
        when(configuration.file(anyString())).thenReturn(new YamlConfiguration());
        doAnswer(invocation -> { invocation.<Runnable>getArgument(1).run(); return null; })
                .when(scheduler).runEntity(eq(sender), any(Runnable.class), any(Runnable.class));
    }

    @Test
    void rejectedWorkersReleaseTheSenderAndCapacityExactlyOnce() {
        try (var bukkit = mockStatic(Bukkit.class)) {
            AtomicInteger attempts = new AtomicInteger();
            doAnswer(invocation -> {
                attempts.incrementAndGet();
                invocation.<Runnable>getArgument(1).run();
                invocation.<Runnable>getArgument(1).run();
                return null;
            }).when(scheduler).runAsync(any(Runnable.class), any(Runnable.class));
            var lookup = new OfflinePlayerLookup(scheduler, configuration, messages);
            for (int index = 0; index < 40; index++) {
                lookup.resolve(context, "Target", "economy", "pay", "essentialsdx.command.pay", true,
                        ignored -> fail("A rejected lookup must not execute its action"));
            }
            assertEquals(40, attempts.get());
            verifyNoInteractions(messages);
            bukkit.verify(() -> Bukkit.getOfflinePlayer("Target"), never());
        }
    }

    @Test
    void permissionRevocationDuringLookupPreventsTheDeferredAction() {
        try (var bukkit = mockStatic(Bukkit.class)) {
            List<Runnable> queued = new ArrayList<>();
            doAnswer(invocation -> { queued.add(invocation.getArgument(0)); return null; })
                    .when(scheduler).runAsync(any(Runnable.class), any(Runnable.class));
            OfflinePlayer target = mock(OfflinePlayer.class);
            when(target.hasPlayedBefore()).thenReturn(true);
            bukkit.when(() -> Bukkit.getOfflinePlayer("Target")).thenReturn(target);
            var lookup = new OfflinePlayerLookup(scheduler, configuration, messages);
            lookup.resolve(context, "Target", "economy", "pay", "essentialsdx.command.pay", true,
                    ignored -> fail("Revoked permissions must prevent deferred actions"));
            assertEquals(1, queued.size());
            when(sender.hasPermission("essentialsdx.command.pay")).thenReturn(false);
            queued.getFirst().run();
            verify(messages).send(sender, "error.no-permission");
        }
    }

    @Test
    void duplicatePendingLookupIsRejectedBeforeStartingMoreWork() {
        try (var bukkit = mockStatic(Bukkit.class)) {
            var lookup = new OfflinePlayerLookup(scheduler, configuration, messages);
            lookup.resolve(context, "Target", "economy", "pay", "essentialsdx.command.pay", true, ignored -> { });
            lookup.resolve(context, "Other", "economy", "pay", "essentialsdx.command.pay", true, ignored -> { });
            verify(scheduler, times(1)).runAsync(any(Runnable.class), any(Runnable.class));
            verify(messages).send(sender, "antiabuse.slow-down");
        }
    }

    @Test
    void namesCannotContainWhitespaceFormattingOrOversizedInput() {
        assertTrue(OfflinePlayerLookup.validName("Player_123"));
        for (String name : new String[]{"", "two words", "<red>Player", "x".repeat(17), "name\n"}) {
            assertFalse(OfflinePlayerLookup.validName(name));
        }
        assertFalse(OfflinePlayerLookup.validName(null));
    }
}
