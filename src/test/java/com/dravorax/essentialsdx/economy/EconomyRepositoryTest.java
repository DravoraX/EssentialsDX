package com.dravorax.essentialsdx.economy;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.math.BigDecimal;
import java.nio.file.*;
import java.util.UUID;
import java.util.logging.Logger;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class EconomyRepositoryTest {
    @TempDir Path root;
    @Test void missingPrimaryWithBackupCannotInitializeEmptyAccounts() throws Exception {
        final Path backup = root.resolve("economy.yml.bak");
        Files.writeString(backup, "accounts: {}\n");
        final var repository = repository();
        assertThrows(IllegalStateException.class, repository::load);
        repository.close();
        assertFalse(Files.exists(root.resolve("economy.yml")));
        assertEquals("accounts: {}\n", Files.readString(backup));
    }
    EconomyRepository repository() {
        var plugin = mock(JavaPlugin.class);
        when(plugin.getDataFolder()).thenReturn(root.toFile());
        when(plugin.getLogger()).thenReturn(Logger.getLogger("economy-test"));
        return new EconomyRepository(plugin, mock(PlatformScheduler.class), "economy.yml");
    }
    @Test void invalidAccountNeverOverwritesOriginalDuringDisable() throws Exception {
        String original = "accounts:\n  broken-uuid:\n    balance: '123'\n";
        Files.writeString(root.resolve("economy.yml"), original);
        var repo = repository();
        assertThrows(IllegalStateException.class, repo::load);
        repo.close();
        assertEquals(original, Files.readString(root.resolve("economy.yml")));
    }
    @Test void boundedLeaderboardMatchesFullSortAcrossTiesAndExtremeLimits() {
        var repo = repository(); repo.load();
        var expected = new java.util.ArrayList<EconomyService.BalanceEntry>();
        for (int i = 0; i < 1500; i++) {
            UUID id = new UUID(0, i + 1); String name = "Account" + i;
            BigDecimal balance = BigDecimal.valueOf((i * 31L) % 277);
            repo.set(id, name, balance, BigDecimal.ZERO, BigDecimal.valueOf(1000));
            expected.add(new EconomyService.BalanceEntry(id, name, balance));
        }
        expected.sort(java.util.Comparator.comparing(EconomyService.BalanceEntry::balance).reversed()
                .thenComparing(EconomyService.BalanceEntry::playerName, String.CASE_INSENSITIVE_ORDER)
                .thenComparing(EconomyService.BalanceEntry::playerId));
        assertEquals(expected.subList(0, 10), repo.top(10));
        assertEquals(expected.subList(0, 100), repo.top(Integer.MAX_VALUE));
        assertEquals(expected.subList(0, 1), repo.top(-1));
        repo.close();
    }
    @Test void finalSaveRejectsLateMutationAndSurvivesReopen() {
        var repo = repository(); repo.load();
        UUID id = UUID.randomUUID();
        assertTrue(repo.set(id, "Test", BigDecimal.TEN, BigDecimal.ZERO, BigDecimal.valueOf(100)).successful());
        repo.close();
        assertThrows(IllegalStateException.class, () -> repo.deposit(id, "Test", BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.valueOf(100)));
        var reopened = repository(); reopened.load();
        assertEquals(0, reopened.balance(id, "Test", BigDecimal.ZERO).compareTo(BigDecimal.TEN)); reopened.close();
    }
    @Test void negativeAccountFailsClosedRatherThanBeingDiscarded() throws Exception {
        String original = "accounts:\n  " + UUID.randomUUID() + ":\n    balance: '-1'\n";
        Files.writeString(root.resolve("economy.yml"), original);
        var repo = repository(); assertThrows(IllegalStateException.class, repo::load); repo.close();
        assertEquals(original, Files.readString(root.resolve("economy.yml")));
    }
    @Test void missingBalanceIsNotSilentlyResetToZero() throws Exception {
        String original = "accounts:\n  " + UUID.randomUUID() + ":\n    name: Test\n";
        Files.writeString(root.resolve("economy.yml"), original);
        var repo = repository(); assertThrows(IllegalStateException.class, repo::load); repo.close();
        assertEquals(original, Files.readString(root.resolve("economy.yml")));
    }
}
