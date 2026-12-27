package com.dravorax.essentialsdx.kits;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Test;

class KitItemsTest {
    static Material type(String name) {
        var type = mock(Material.class); when(type.name()).thenReturn(name); when(type.isItem()).thenReturn(true); return type;
    }
    static ItemStack stack(Material type, int amount, int maximum) {
        var item = mock(ItemStack.class); var count = new AtomicInteger(amount);
        when(item.getType()).thenReturn(type); when(item.getAmount()).thenAnswer(call -> count.get());
        doAnswer(call -> { count.set(call.getArgument(0)); return null; }).when(item).setAmount(anyInt());
        when(item.getMaxStackSize()).thenReturn(maximum);
        when(item.clone()).thenAnswer(call -> stack(type, count.get(), maximum));
        when(item.isSimilar(any())).thenAnswer(call -> ((ItemStack)call.getArgument(0)).getType() == type);
        return item;
    }
    @Test void fullInventoryKeepsEveryItemAndNeverMutatesInput() {
        var before = new ItemStack[41]; Material stone = type("STONE");
        for (int i = 0; i < 36; i++) before[i] = stack(stone,64,64);
        var bread = stack(type("BREAD"),16,64);
        var plan = KitItems.plan(before,List.of(new KitItems.Stack(0,bread)),true);
        assertEquals(0,plan.delivered()); assertEquals(16,plan.leftovers().getFirst().item().getAmount());
        assertEquals(16,bread.getAmount()); for(int i=0;i<36;i++)assertEquals(64,before[i].getAmount());
    }
    @Test void partialStackMergeConservesCountsAndDoesNotOverwriteEquipment() {
        Material stone=type("STONE"),boots=type("DIAMOND_BOOTS"),shield=type("SHIELD");
        var before=new ItemStack[41];for(int i=0;i<36;i++)before[i]=stack(stone,64,64);before[0].setAmount(60);
        before[36]=stack(boots,1,1);before[40]=stack(shield,1,1);
        var plan=KitItems.plan(before,List.of(new KitItems.Stack(0,stack(stone,10,64)),new KitItems.Stack(36,stack(boots,1,1)),new KitItems.Stack(40,stack(shield,1,1))),true);
        assertEquals(4,plan.delivered());assertEquals(3,plan.leftovers().size());assertEquals(6,plan.leftovers().getFirst().item().getAmount());
        assertEquals(64,plan.after()[0].getAmount());assertEquals(60,before[0].getAmount());
    }
    @Test void compatibleArmorAndExplicitOffhandUseEmptyEquipmentSlots() {
        Material boots=type("DIAMOND_BOOTS"),shield=type("SHIELD");
        var plan=KitItems.plan(new ItemStack[41],List.of(new KitItems.Stack(0,stack(boots,1,1)),new KitItems.Stack(40,stack(shield,1,1))),true);
        assertSame(boots,plan.after()[36].getType());assertSame(shield,plan.after()[40].getType());assertNull(plan.after()[0]);assertEquals(2,plan.delivered());
    }
    @Test void invalidArmorSlotCannotEquipAnOrdinaryItem() {
        Material bread=type("BREAD");var plan=KitItems.plan(new ItemStack[41],List.of(new KitItems.Stack(39,stack(bread,1,64))),true);
        assertNull(plan.after()[39]);assertSame(bread,plan.after()[0].getType());
    }
    @Test void disabledAutoEquipUsesStorageAndPlanOutputsAreDefensiveCopies() {
        var plan=KitItems.plan(new ItemStack[41],List.of(new KitItems.Stack(36,stack(type("DIAMOND_BOOTS"),1,1))),false);
        assertNull(plan.after()[36]);assertNotNull(plan.after()[0]);var copy=plan.after();copy[0].setAmount(0);assertEquals(1,plan.after()[0].getAmount());
    }
    @Test void invalidItemAndInventoryShapesAreRejected() {
        assertThrows(IllegalArgumentException.class,()->new KitItems.Stack(41,stack(type("STONE"),1,64)));
        assertThrows(IllegalArgumentException.class,()->new KitItems.Stack(0,stack(type("STONE"),65,64)));
        assertThrows(IllegalArgumentException.class,()->KitItems.plan(new ItemStack[36],List.of(),true));
    }
    @Test void nativeSnapshotAndApplyNeverReadOrReplaceExtraBodyOrSaddleSlots() {
        var inventory=mock(org.bukkit.inventory.PlayerInventory.class);
        when(inventory.getContents()).thenThrow(new AssertionError("Bulk native contents include extra slots"));
        var snapshot=KitItems.snapshot(inventory);assertEquals(41,snapshot.length);
        var plan=KitItems.plan(snapshot,List.of(new KitItems.Stack(0,stack(type("STONE"),1,64))),true);
        KitItems.apply(inventory,plan);
        verify(inventory).setItem(eq(0),any(ItemStack.class));
        verify(inventory,never()).setContents(any());verify(inventory,never()).getItem(41);verify(inventory,never()).getItem(42);
        verify(inventory,never()).setItem(eq(41),any());verify(inventory,never()).setItem(eq(42),any());
    }
}
