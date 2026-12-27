package com.dravorax.essentialsdx.signs;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.AdditionalMatchers.aryEq;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.Sign;
import org.bukkit.block.sign.Side;
import org.bukkit.block.sign.SignSide;
import org.bukkit.command.PluginCommand;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.SignChangeEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

@SuppressWarnings("deprecation")
final class SignsListenerTest {
    private final JavaPlugin plugin = mock(JavaPlugin.class);
    private final ConfigurationManager configurations = mock(ConfigurationManager.class);
    private final MessageService messages = mock(MessageService.class);
    private final PlatformScheduler scheduler = mock(PlatformScheduler.class);
    private final YamlConfiguration config = new YamlConfiguration();
    private final Player player = mock(Player.class);
    private final UUID playerId = UUID.randomUUID();
    private final World world = mock(World.class);
    private final Block block = mock(Block.class);
    private final Sign sign = mock(Sign.class);
    private final PersistentDataContainer data = mock(PersistentDataContainer.class);
    private final SignSide front = mock(SignSide.class);
    private final PluginCommand command = mock(PluginCommand.class);
    private SignsListener listener;
    private NamespacedKey marker;

    @BeforeEach void setup() {
        when(plugin.getName()).thenReturn("EssentialsDX");
        when(plugin.getLogger()).thenReturn(java.util.logging.Logger.getAnonymousLogger());
        when(configurations.file(SignsListener.FILE)).thenReturn(config);
        config.set("enabled", true);
        config.set("audit-creation", false);
        when(player.getUniqueId()).thenReturn(playerId);
        when(player.getName()).thenReturn("Builder");
        when(player.hasPermission(anyString())).thenReturn(true);
        when(world.getUID()).thenReturn(UUID.randomUUID());
        when(world.isChunkLoaded(anyInt(), anyInt())).thenReturn(true);
        when(world.getBlockAt(anyInt(), anyInt(), anyInt())).thenReturn(block);
        when(world.getBlockAt(any(Location.class))).thenReturn(block);
        when(block.getLocation()).thenReturn(new Location(world, 12, 64, 7));
        when(block.getType()).thenReturn(Material.OAK_SIGN);
        when(block.getState()).thenReturn(sign);
        when(sign.getPersistentDataContainer()).thenReturn(data);
        when(sign.getSide(Side.FRONT)).thenReturn(front);
        when(sign.update(false, false)).thenReturn(true);
        when(messages.legacy(anyString(), anyMap())).thenAnswer(invocation -> invocation.getArgument(0));
        when(plugin.getCommand("kit")).thenReturn(command);
        listener = new SignsListener(plugin, configurations, messages, scheduler);
        marker = new NamespacedKey(plugin, "interactive_sign");
    }

    @Test void creationCommitsPdcOnlyOnTheDeferredOwningRegion() {
        final SignChangeEvent event = createEvent();
        listener.onSignChange(event);
        assertFalse(event.isCancelled());
        verify(data, never()).set(any(), any(), any());
        listener.finishSignChange(event);
        final Runnable commit = regionTask();
        for (int i = 0; i < 4; i++) when(front.getLine(i)).thenReturn(event.getLine(i));
        commit.run();
        verify(data).set(marker, PersistentDataType.STRING, "1|kit|starter");
        verify(sign).setWaxed(true);
        verify(sign).update(false, false);
    }

    @Test void lateProtectionCancellationNeverCreatesAMarker() {
        final SignChangeEvent event = createEvent();
        listener.onSignChange(event);
        event.setCancelled(true);
        listener.finishSignChange(event);
        verifyNoInteractions(scheduler);
        verify(data, never()).set(any(), any(), any());
    }

    @Test void evenCancellationAfterMonitorIsRecheckedBeforeCommit() {
        final SignChangeEvent event = createEvent();
        listener.onSignChange(event);
        listener.finishSignChange(event);
        final Runnable commit = regionTask();
        event.setCancelled(true);
        commit.run();
        verify(data, never()).set(any(), any(), any());
    }

    @Test void replacedOrUnloadedSignIsNotReactivatedAndNoChunkIsLoaded() {
        final SignChangeEvent event = createEvent();
        listener.onSignChange(event);
        listener.finishSignChange(event);
        when(world.isChunkLoaded(anyInt(), anyInt())).thenReturn(false);
        regionTask().run();
        verify(world, never()).getChunkAt(anyInt(), anyInt());
        verify(data, never()).set(any(), any(), any());
    }

    @Test void signCreationRequiresBaseAndTypePermissions() {
        when(player.hasPermission("essentialsdx.signs.create.kit")).thenReturn(false);
        final SignChangeEvent event = createEvent();
        listener.onSignChange(event);
        assertTrue(event.isCancelled());
        listener.finishSignChange(event);
        verifyNoInteractions(scheduler);
        verify(messages).send(player, "error.no-permission");
    }

    @Test void controlWordsAndBackSideCreationAreRejected() {
        final SignChangeEvent event = new SignChangeEvent(block, player,
                new String[] {"[edx]", "kit", "edit", ""}, Side.FRONT);
        listener.onSignChange(event);
        assertTrue(event.isCancelled());
        final SignChangeEvent back = new SignChangeEvent(block, player,
                new String[] {"[edx]", "kit", "starter", ""}, Side.BACK);
        listener.onSignChange(back);
        assertTrue(back.isCancelled());
        verifyNoInteractions(scheduler);
    }

    @Test void clickExecutesOnlyOwnedCommandAsPlayerAfterPermissionRecheck() {
        markKit();
        final PlayerInteractEvent event = interact(EquipmentSlot.HAND);
        listener.onInteract(event);
        final Runnable callback = entityTask();
        verify(command, never()).execute(any(), anyString(), any());
        callback.run();
        verify(command).execute(eq(player), eq("kit"), aryEq(new String[] {"starter"}));
        assertNotEquals(Event.Result.DENY, event.useInteractedBlock(), "Observer must not cancel protection events");
    }

    @Test void permissionRevokedBetweenClickAndExecutionBlocksTheAction() {
        markKit();
        listener.onInteract(interact(EquipmentSlot.HAND));
        final Runnable callback = entityTask();
        when(player.hasPermission("essentialsdx.command.kit")).thenReturn(false);
        callback.run();
        verifyNoInteractions(command);
        verify(messages).send(player, "error.no-permission");
    }

    @Test void rapidClicksQueueOnlyOneActionAndDisableCancelsIt() {
        markKit();
        listener.onInteract(interact(EquipmentSlot.HAND));
        listener.onInteract(interact(EquipmentSlot.HAND));
        final Runnable callback = entityTask();
        config.set("enabled", false);
        callback.run();
        verifyNoInteractions(command);
    }

    @Test void lateProtectionDenialBlocksAQueuedAction() {
        markKit();
        final PlayerInteractEvent event = interact(EquipmentSlot.HAND);
        listener.onInteract(event);
        final Runnable callback = entityTask();
        event.setUseInteractedBlock(Event.Result.DENY);
        callback.run();
        verifyNoInteractions(command);
    }

    @Test void explosionsProtectOnlyMarkedSignsWithoutSnapshottingOrdinaryBlocks() {
        markKit();
        final Block stone = mock(Block.class);
        when(stone.getType()).thenReturn(Material.STONE);
        final var event = mock(org.bukkit.event.entity.EntityExplodeEvent.class);
        final java.util.List<Block> affected = new java.util.ArrayList<>(java.util.List.of(stone, block));
        when(event.blockList()).thenReturn(affected);
        listener.onEntityExplosion(event);
        assertEquals(java.util.List.of(stone), affected);
        verify(stone, never()).getState();
    }

    @Test void offhandCancelledBlockUseAndDecorativeLookalikesDoNothing() {
        markKit();
        listener.onInteract(interact(EquipmentSlot.OFF_HAND));
        final PlayerInteractEvent denied = interact(EquipmentSlot.HAND);
        denied.setUseInteractedBlock(Event.Result.DENY);
        listener.onInteract(denied);
        when(data.get(marker, PersistentDataType.STRING)).thenReturn(null);
        listener.onInteract(interact(EquipmentSlot.HAND));
        verifyNoInteractions(scheduler, command);
    }

    @Test void commandPermissionAndBothSignPermissionsAreRequired() {
        markKit();
        for (String permission : new String[] {"essentialsdx.signs.use", "essentialsdx.signs.use.kit",
                "essentialsdx.command.kit"}) {
            when(player.hasPermission(permission)).thenReturn(false);
            listener.onInteract(interact(EquipmentSlot.HAND));
            when(player.hasPermission(permission)).thenReturn(true);
        }
        verifyNoInteractions(scheduler, command);
    }

    @Test void cooldownIsSharedPerPlayerAndQuitAndShutdownReleaseIt() {
        assertTrue(listener.reserveUse(playerId, 1000, 100));
        assertFalse(listener.reserveUse(playerId, 1099, 100));
        assertTrue(listener.reserveUse(playerId, 1100, 100));
        listener.onQuit(new PlayerQuitEvent(player, "quit"));
        assertTrue(listener.reserveUse(playerId, 1101, 100));
        listener.close();
        markKit();
        listener.onInteract(interact(EquipmentSlot.HAND));
        verifyNoInteractions(scheduler);
    }

    @Test void breakRequiresBothBaseAndTypeAndRespectsDisable() {
        markKit();
        when(player.hasPermission("essentialsdx.signs.break.kit")).thenReturn(false);
        final BlockBreakEvent event = new BlockBreakEvent(block, player);
        listener.onBreak(event);
        assertTrue(event.isCancelled());
        config.set("enabled", false);
        final BlockBreakEvent disabled = new BlockBreakEvent(block, player);
        listener.onBreak(disabled);
        assertFalse(disabled.isCancelled());
    }

    private SignChangeEvent createEvent() {
        return new SignChangeEvent(block, player, new String[] {"[edx]", "kit", "starter", ""}, Side.FRONT);
    }
    private PlayerInteractEvent interact(final EquipmentSlot hand) {
        return new PlayerInteractEvent(player, Action.RIGHT_CLICK_BLOCK, null, block,
                org.bukkit.block.BlockFace.NORTH, hand);
    }
    private void markKit() { when(data.get(marker, PersistentDataType.STRING)).thenReturn("1|kit|starter"); }
    private Runnable regionTask() {
        final ArgumentCaptor<Runnable> callback = ArgumentCaptor.forClass(Runnable.class);
        verify(scheduler).runRegion(any(Location.class), callback.capture(), any(Runnable.class));
        return callback.getValue();
    }
    private Runnable entityTask() {
        final ArgumentCaptor<Runnable> callback = ArgumentCaptor.forClass(Runnable.class);
        verify(scheduler).runEntity(eq(player), callback.capture(), any(Runnable.class));
        return callback.getValue();
    }
}
