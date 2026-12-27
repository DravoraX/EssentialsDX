package com.dravorax.essentialsdx.command;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.menu.CaseMenuController;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.moderation.ModerationRepository;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

class CaseCommandsTest {
    @Test void noArgumentsOpensPlayerDeskWithoutLegacySqlRead() {
        var h = new Harness(); assertTrue(h.commands.cases(h.context()));
        verify(h.menu).open(h.player); verifyNoInteractions(h.repository);
    }
    @Test void disabledGuiRetainsExplicitChatAndConsoleListBehavior() {
        var h = new Harness(); when(h.menu.enabled()).thenReturn(false); h.commands.cases(h.context());
        verify(h.repository).cases(0); verify(h.menu, never()).open(any());
        var console = mock(CommandSender.class); h.commands.cases(new CommandContext(console, "cases", new String[]{}, h.messages));
        verify(h.repository, times(2)).cases(0);
    }
    @Test void explicitGuiSelectsStatusAndConvertsOneBasedPage() {
        var h = new Harness(); h.commands.cases(h.context("gui", "3", "closed"));
        verify(h.menu).open(h.player, "CLOSED", 2); verifyNoInteractions(h.repository);
    }
    @Test void invalidPageCannotStartGuiOrSqlWork() {
        var h = new Harness();
        for (String page : List.of("0", "-1", "wrong", "999999999999")) h.commands.cases(h.context("gui", page, "all"));
        verify(h.menu, never()).open(any(), anyString(), anyInt()); verifyNoInteractions(h.repository);
    }
    @Test void consoleGuiHasRecognizedPlayersOnlyMessage() {
        var h = new Harness(); var console = mock(CommandSender.class);
        h.commands.cases(new CommandContext(console, "cases", new String[]{"gui"}, h.messages));
        verify(h.messages).send(console, "error.players-only"); verifyNoInteractions(h.repository);
    }
    private static final class Harness {
        final ConfigurationManager configs = mock(ConfigurationManager.class); final ModerationRepository repository = mock(ModerationRepository.class);
        final MessageService messages = mock(MessageService.class); final PlatformScheduler scheduler = mock(PlatformScheduler.class);
        final Player player = mock(Player.class); final CaseMenuController menu = mock(CaseMenuController.class);
        final CaseCommands commands = new CaseCommands(repository, configs, messages, scheduler);
        Harness() { when(configs.file(anyString())).thenReturn(new YamlConfiguration()); when(player.getUniqueId()).thenReturn(java.util.UUID.randomUUID()); when(menu.enabled()).thenReturn(true); commands.menu(menu); when(repository.cases(anyInt())).thenReturn(CompletableFuture.completedFuture(List.of())); }
        CommandContext context(String... args) { return new CommandContext(player, "cases", args, messages); }
    }
}
