package com.dravorax.essentialsdx.command;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.menu.HelpMenuController;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.user.UserStateService;
import org.bukkit.command.CommandSender;
import org.junit.jupiter.api.Test;

class HelpCommandRoutingTest {
    @Test
    void playerAndAdminCommandsSelectTheirOwnGuides() {
        var messages = mock(MessageService.class);
        var sender = mock(CommandSender.class);
        var help = mock(HelpMenuController.class);
        var commands = new PlayerInformationCommands(mock(UserStateService.class),
                mock(ConfigurationManager.class), messages, help);

        assertTrue(commands.help(new CommandContext(sender, "help", new String[]{"travel"}, messages)));
        assertTrue(commands.adminHelp(new CommandContext(sender, "admin", new String[]{"help", "all-commands"}, messages)));
        verify(help).show(sender, HelpMenuController.View.PLAYER, "travel");
        verify(help).show(sender, HelpMenuController.View.ADMIN, "all-commands");
    }

    @Test
    void adminCommandRecognizesOnlyTheHelpSubcommand() {
        var messages = mock(MessageService.class);
        var sender = mock(CommandSender.class);
        var help = mock(HelpMenuController.class);
        var commands = new PlayerInformationCommands(mock(UserStateService.class),
                mock(ConfigurationManager.class), messages, help);

        assertTrue(commands.adminHelp(new CommandContext(sender, "admin", new String[]{"reload"}, messages)));
        verify(messages).send(eq(sender), eq("error.invalid-arguments"), any());
        verify(help, never()).show(eq(sender), any(), anyString());
    }
}
