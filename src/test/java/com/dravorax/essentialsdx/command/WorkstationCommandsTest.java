package com.dravorax.essentialsdx.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;
import org.bukkit.inventory.view.builder.InventoryViewBuilder;
import org.junit.jupiter.api.Test;

class WorkstationCommandsTest {
    @Test void portableConfigurationSupportsStandardAndLocationBuilders() {
        final InventoryViewBuilder<?> standard = mock(InventoryViewBuilder.class);
        WorkstationCommands.configurePortable(standard);
        org.mockito.Mockito.verifyNoInteractions(standard);
        final var located = mock(org.bukkit.inventory.view.builder.LocationInventoryViewBuilder.class);
        WorkstationCommands.configurePortable(located);
        verify(located).checkReachable(false);
    }

    @Test
    void allSixWorkstationsHaveDistinctPermissionedCommandLabels() {
        assertEquals(Set.of("workbench", "anvil", "grindstone", "smithingtable", "loom", "enchantingtable"),
                Arrays.stream(WorkstationCommands.Station.values())
                        .map(WorkstationCommands.Station::command).collect(Collectors.toSet()));
        for (final WorkstationCommands.Station station : WorkstationCommands.Station.values()) {
            assertEquals("essentialsdx.command." + station.command(), station.permission());
        }
    }

    @Test
    void spigotTitleBridgeUsesPublicBuilderInterface() {
        final InventoryViewBuilder<?> builder = mock(InventoryViewBuilder.class);
        WorkstationCommands.applyTitle(builder, "§aAɴᴠɪʟ");
        verify(builder).title("§aAɴᴠɪʟ");
    }
}
