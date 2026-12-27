package com.dravorax.essentialsdx.regional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.dravora.multiregion.api.player.FencedPlayerWrite;
import com.dravora.multiregion.api.player.PlayerDataRestoreContext;
import com.dravorax.essentialsdx.command.NicknameCommands;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.sql.DriverManager;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

@EnabledIfEnvironmentVariable(named = "EDX_TEST_POSTGRES_URL", matches = "jdbc:postgresql://127[.]0[.]0[.]1:55439/edx_test.*")
class RegionalNicknamesPostgresTest {
    @Test void adoptsSharedNicknameAndRejectsStaleWorkerEdits() throws Exception {
        String db = System.getenv("EDX_TEST_POSTGRES_URL");
        String schema = "edx_nickname_test_" + UUID.randomUUID().toString().replace("-", "");
        try (var connection = DriverManager.getConnection(db, "edxtest", "");
             var statement = connection.createStatement()) {
            statement.execute("CREATE SCHEMA " + schema);
        }

        UUID id = UUID.randomUUID();
        var sourceAuthority = mock(RegionalPreferences.class);
        var destinationAuthority = mock(RegionalPreferences.class);
        var original = new FencedPlayerWrite(UUID.randomUUID(), "eu-worker", "eu", 1, 0);
        when(sourceAuthority.authority(id)).thenReturn(Optional.of(original));
        var player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(id);
        var commands = mock(NicknameCommands.class);
        var scheduler = mock(PlatformScheduler.class);
        doAnswer(task -> { task.<Runnable>getArgument(1).run(); return null; })
                .when(scheduler).runEntity(eq(player), any(), any());
        try {
            String isolated = db + (db.contains("?") ? "&" : "?") + "currentSchema=" + schema;
            try (var source = new RegionalLedger(isolated, "edxtest", "");
                 var destination = new RegionalLedger(isolated, "edxtest", "");
                 var sourceQueue = new PlayerWriteQueue();
                 var destinationQueue = new PlayerWriteQueue();
                 var sourceNicknames = new RegionalNicknames(sourceAuthority, source, sourceQueue, scheduler, true);
                 var destinationNicknames = new RegionalNicknames(destinationAuthority, destination, destinationQueue, scheduler, true)) {
                sourceNicknames.begin(player, commands);
                drain(sourceQueue, id);
                Object originalVisit = sourceNicknames.session(id);
                assertNotNull(originalVisit);
                sourceNicknames.change(id, "Basil", "Blue Basil", originalVisit, () -> true).get(3, TimeUnit.SECONDS);
                sourceNicknames.retire(id);
                sourceNicknames.begin(player, commands);
                drain(sourceQueue, id);
                Object rollbackVisit = sourceNicknames.session(id);
                assertNotSame(originalVisit, rollbackVisit);
                assertThrows(ExecutionException.class, () -> sourceNicknames.change(id, "Basil", "Stale", originalVisit, () -> true)
                        .get(3, TimeUnit.SECONDS));

                var restored = new PlayerDataRestoreContext(UUID.randomUUID(), UUID.randomUUID(), "sa-worker", "sa", 1, 2);
                destination.restore(id, restored);
                when(destinationAuthority.authority(id)).thenReturn(Optional.of(restored.authority()));
                destinationNicknames.begin(player, commands);
                drain(destinationQueue, id);
                assertEquals("Blue Basil", destinationNicknames.nickname(id));
                assertThrows(ExecutionException.class, () -> sourceNicknames.change(id, "Basil", "Stale", rollbackVisit, () -> true)
                        .get(3, TimeUnit.SECONDS));
                Object destinationVisit = destinationNicknames.session(id);
                assertNotNull(destinationVisit);
                assertThrows(ExecutionException.class, () -> destinationNicknames.change(id, "Basil", "Denied", destinationVisit, () -> false)
                        .get(3, TimeUnit.SECONDS));
                assertEquals("Blue Basil", destinationNicknames.nickname(id));
                destinationNicknames.change(id, "Basil", null, destinationVisit, () -> true).get(3, TimeUnit.SECONDS);
                destinationNicknames.retire(id);
                destinationNicknames.begin(player, commands);
                drain(destinationQueue, id);
                assertNull(destinationNicknames.nickname(id));
            }
        } finally {
            try (var connection = DriverManager.getConnection(db, "edxtest", "");
                 var statement = connection.createStatement()) {
                statement.execute("DROP SCHEMA " + schema + " CASCADE");
            }
        }
    }

    private static void drain(PlayerWriteQueue writes, UUID id) throws Exception {
        writes.submit(id, () -> null).get(3, TimeUnit.SECONDS);
    }
}

