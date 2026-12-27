package com.dravorax.essentialsdx.command;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import java.nio.charset.StandardCharsets;
import org.bukkit.Keyed;
import org.bukkit.NamespacedKey;
import org.junit.jupiter.api.Test;

class EnchantmentCompatibilityTest {
    @Test void enchantmentLabelUsesTheStableKeyedContract() {
        var keyed=mock(Keyed.class);
        when(keyed.getKey()).thenReturn(NamespacedKey.minecraft("sharpness"));
        assertEquals("sharpness",ItemCommands.enchantmentName(keyed));
        verify(keyed).getKey();verifyNoMoreInteractions(keyed);
    }
    @Test void bothCommandAndTabCompletionBytecodeAvoidTheNewerSnapshotOnlyHelper() throws Exception {
        for(var type:new Class<?>[]{ItemCommands.class,CommandInstaller.class}) {
            try(var input=type.getResourceAsStream(type.getSimpleName()+".class")) {
                assertNotNull(input);
                assertFalse(new String(input.readAllBytes(),StandardCharsets.ISO_8859_1).contains("getKeyOrThrow"),type.getName());
            }
        }
    }
}
