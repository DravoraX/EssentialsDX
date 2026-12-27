package com.dravorax.essentialsdx.command;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.dravorax.essentialsdx.api.service.HomeService;
import com.dravorax.essentialsdx.api.service.RtpService;
import com.dravorax.essentialsdx.api.service.WarpService;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.home.DefaultHomeService;
import com.dravorax.essentialsdx.menu.MenuController;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.region.RegionProviderRegistry;
import com.dravorax.essentialsdx.storage.LocationRepository;
import com.dravorax.essentialsdx.teleport.TeleportCoordinator;
import com.dravorax.essentialsdx.user.UserStateService;
import java.util.function.Consumer;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

class DestinationRtpCommandsTest {
    @Test
    void noArgumentUsesDefaultDestinationWhenSelectorIsDisabled() {
        final Harness harness = new Harness(false);

        harness.commands.rtp(new CommandContext(harness.player, "rtp", new String[0], harness.messages));

        verify(harness.rtp).randomTeleport(harness.player, "overworld");
        verifyNoInteractions(harness.menus);
    }

    @Test
    void namedDestinationStartsDirectlyWithoutConfirmation() {
        final Harness harness = new Harness(true);

        harness.commands.rtp(new CommandContext(harness.player, "rtp", new String[] {"nether"}, harness.messages));

        verify(harness.rtp).randomTeleport(harness.player, "nether");
        verifyNoInteractions(harness.menus);
    }

    @Test
    void selectorPassesItsDestinationDirectlyToTheRtpService() {
        final Harness harness = new Harness(true);

        harness.commands.rtp(new CommandContext(harness.player, "rtp", new String[0], harness.messages));

        final org.mockito.ArgumentCaptor<Consumer<String>> captor = org.mockito.ArgumentCaptor.captor();
        verify(harness.menus).openRtp(org.mockito.ArgumentMatchers.eq(harness.player), captor.capture());
        captor.getValue().accept("end");
        verify(harness.rtp).randomTeleport(harness.player, "end");
    }

    @Test
    void legacyConfirmSuffixStillStartsTheNamedDestination() {
        final Harness harness = new Harness(true);
        harness.commands.rtp(new CommandContext(harness.player, "rtp",
                new String[] {"nether", "confirm"}, harness.messages));
        verify(harness.rtp).randomTeleport(harness.player, "nether");
        verifyNoInteractions(harness.menus);
    }

    @Test
    void invalidExtraArgumentsDoNotStartASearch() {
        final Harness harness = new Harness(true);
        harness.commands.rtp(new CommandContext(harness.player, "rtp",
                new String[] {"nether", "invalid"}, harness.messages));
        verifyNoInteractions(harness.rtp, harness.menus);
        verify(harness.messages).send(harness.player, "error.invalid-arguments",
                java.util.Map.of("usage", "/rtp [destination]"));
    }

    private static final class Harness {
        final Player player = mock(Player.class);
        final MessageService messages = mock(MessageService.class);
        final MenuController menus = mock(MenuController.class);
        final RtpService rtp = mock(RtpService.class);
        final DestinationCommands commands;

        Harness(final boolean selector) {
            final YamlConfiguration rtpConfig = new YamlConfiguration();
            rtpConfig.set("world-selection-menu", selector);
            rtpConfig.set("default-destination", "overworld");
            final ConfigurationManager configurations = mock(ConfigurationManager.class);
            when(configurations.file("modules/rtp/config.yml")).thenReturn(rtpConfig);
            commands = new DestinationCommands(mock(HomeService.class), mock(DefaultHomeService.class),
                    mock(WarpService.class), mock(LocationRepository.class), mock(TeleportCoordinator.class), rtp,
                    mock(UserStateService.class), mock(RegionProviderRegistry.class), menus, messages, configurations,
                    mock(com.dravorax.essentialsdx.platform.PlatformScheduler.class));
        }
    }
}
