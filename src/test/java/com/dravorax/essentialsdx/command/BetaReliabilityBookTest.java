package com.dravorax.essentialsdx.command;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.BookMeta;
import org.bukkit.persistence.*;
import org.junit.jupiter.api.Test;
class BetaReliabilityBookTest {
    static class Fixture {
        final Player player=mock(Player.class);final PlayerInventory inventory=mock(PlayerInventory.class);
        final ItemStack original=mock(ItemStack.class),copy=mock(ItemStack.class);final BookMeta meta=mock(BookMeta.class);
        final PersistentDataContainer data=mock(PersistentDataContainer.class);final MessageService messages=mock(MessageService.class);
        final ItemCommands commands=new ItemCommands(mock(ConfigurationManager.class),mock(PlatformScheduler.class),messages);
        Fixture() {
            when(player.getInventory()).thenReturn(inventory);when(inventory.getItemInMainHand()).thenReturn(original);
            when(original.getItemMeta()).thenReturn(meta);when(original.clone()).thenReturn(copy);
            when(copy.getItemMeta()).thenReturn(meta);when(copy.getType()).thenReturn(Material.WRITABLE_BOOK);
            when(copy.setItemMeta(any())).thenReturn(true);when(copy.getAmount()).thenReturn(1);when(meta.getPersistentDataContainer()).thenReturn(data);
        }
        void run(String... args){commands.book(new CommandContext(player,"book",args,messages));}
    }
    @Test void validWritableTitleUsesPersistentDraftInsteadOfUnsupportedNativeTitleSetter() {
        var f=new Fixture();f.run("title","AuditTitle");
        verify(f.meta,never()).setTitle(anyString());
        verify(f.data).set(NamespacedKey.fromString("essentialsdx:book_draft_title"),PersistentDataType.STRING,"AuditTitle");
        verify(f.inventory).setItemInMainHand(f.copy);verify(f.original,never()).setType(any());
    }
    @Test void invalidTitlesDoNotPublishAnItemChange() {
        for(String title:new String[]{""," ","a".repeat(33),"bad\nline"}) {
            var f=new Fixture();f.run("title",title);verify(f.inventory,never()).setItemInMainHand(any());
            verify(f.data,never()).set(any(),any(),any());verify(f.messages).send(f.player,"items.book-invalid-title");
        }
    }
    @Test void stackedUnsignNeverConvertsOrPublishesTheStack() {
        var f=new Fixture();when(f.copy.getType()).thenReturn(Material.WRITTEN_BOOK);when(f.copy.getAmount()).thenReturn(2);
        f.run("unsign");verify(f.copy,never()).setType(any());verify(f.inventory,never()).setItemInMainHand(any());
        verify(f.messages).send(f.player,"items.book-single");
    }
    @Test void signingConvertsWritableMetadataBeforeApplyingItToTheWrittenBook() {
        var f=new Fixture();var signed=mock(BookMeta.class);var factory=mock(ItemFactory.class);
        when(f.player.getName()).thenReturn("Fixture");
        when(f.data.getOrDefault(NamespacedKey.fromString("essentialsdx:book_draft_title"),PersistentDataType.STRING,"")).thenReturn("AuditTitle");
        when(f.data.getOrDefault(NamespacedKey.fromString("essentialsdx:book_draft_author"),PersistentDataType.STRING,"Fixture")).thenReturn("Fixture");
        when(factory.asMetaFor(f.meta,Material.WRITTEN_BOOK)).thenReturn(signed);when(signed.setTitle("AuditTitle")).thenReturn(true);
        when(signed.getPersistentDataContainer()).thenReturn(f.data);
        // CraftBukkit rejects the unconverted source metadata on a different book type.
        when(f.copy.setItemMeta(f.meta)).thenReturn(false);
        try(var bukkit=mockStatic(Bukkit.class)) {
            bukkit.when(Bukkit::getItemFactory).thenReturn(factory);f.run("sign");
            verify(f.copy).setType(Material.WRITTEN_BOOK);verify(f.copy).setItemMeta(signed);
            verify(signed).setTitle("AuditTitle");verify(signed).setAuthor("Fixture");verify(f.inventory).setItemInMainHand(f.copy);
        }
    }
    @Test void unsigningPublishesTheConvertedDraftWithTheOriginalTitleAndAuthor() {
        var f=new Fixture();var draft=mock(BookMeta.class);var factory=mock(ItemFactory.class);
        when(f.copy.getType()).thenReturn(Material.WRITTEN_BOOK);
        when(f.meta.hasTitle()).thenReturn(true);when(f.meta.getTitle()).thenReturn("AuditTitle");
        when(f.meta.hasAuthor()).thenReturn(true);when(f.meta.getAuthor()).thenReturn("AuditAuthor");
        when(factory.asMetaFor(f.meta,Material.WRITABLE_BOOK)).thenReturn(draft);
        try(var bukkit=mockStatic(Bukkit.class)) {
            bukkit.when(Bukkit::getItemFactory).thenReturn(factory);f.run("unsign");
            var order=inOrder(f.data,factory,f.copy,f.inventory);
            order.verify(f.data).set(NamespacedKey.fromString("essentialsdx:book_draft_title"),PersistentDataType.STRING,"AuditTitle");
            order.verify(f.data).set(NamespacedKey.fromString("essentialsdx:book_draft_author"),PersistentDataType.STRING,"AuditAuthor");
            order.verify(factory).asMetaFor(f.meta,Material.WRITABLE_BOOK);
            order.verify(f.copy).setType(Material.WRITABLE_BOOK);order.verify(f.copy).setItemMeta(draft);
            order.verify(f.inventory).setItemInMainHand(f.copy);
        }
    }
}
