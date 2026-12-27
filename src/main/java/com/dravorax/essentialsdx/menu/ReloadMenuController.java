package com.dravorax.essentialsdx.menu;

import com.dravorax.essentialsdx.config.ConfigurationException;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.module.ModuleManager;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.inventory.*;
import org.bukkit.inventory.*;

/** Player-owned, single-use reload reviews. Disk work and backups never run on a region. */
public final class ReloadMenuController implements Listener, AutoCloseable {
    public static final String FILE = "modules/core/reload-menu.yml";
    private static final List<Integer> SLOTS = List.of(10,11,12,13,14,15,16,19,20,21,22,23,24,25,28,29,30,31,32,33,34);
    private final ConfigurationManager configs;
    private final ModuleManager modules;
    private final PlatformScheduler scheduler;
    private final MessageService messages;
    private final java.util.logging.Logger logger;
    private final Semaphore capacity = new Semaphore(16);
    private final ConcurrentMap<UUID,Object> working = new ConcurrentHashMap<>();
    private volatile boolean closed;
    private static final class Review {
        final ConfigurationManager.ReviewedState baseline;
        final long expires = System.nanoTime() + TimeUnit.SECONDS.toNanos(60);
        final AtomicBoolean used = new AtomicBoolean();
        Review(ConfigurationManager.ReviewedState baseline) { this.baseline = baseline; }
    }
    private static final class Page implements InventoryHolder {
        final UUID owner; final Map<Integer,Runnable> actions = new HashMap<>();
        Inventory inventory; boolean pending;
        Page(UUID owner) { this.owner=owner; }
        @Override public Inventory getInventory() { return inventory; }
    }
    public ReloadMenuController(ConfigurationManager configs, ModuleManager modules, PlatformScheduler scheduler,
                                MessageService messages, java.util.logging.Logger logger) {
        this.configs=configs;this.modules=modules;this.scheduler=scheduler;this.messages=messages;
        this.logger=logger==null?java.util.logging.Logger.getLogger("EssentialsDX"):logger;
    }
    private boolean allowed(Player player) {
        return !closed && player.isOnline() && player.hasPermission("essentialsdx.command.essentialsdx")
                && player.hasPermission("essentialsdx.admin.reload");
    }
    private void work(Player player, Runnable action) {
        Object ticket=new Object(); UUID id=player.getUniqueId();
        if (!capacity.tryAcquire()) { messages.sendRaw(player,"<orange>A configuration check is busy. Try again shortly.</orange>");return; }
        if (working.putIfAbsent(id,ticket)!=null) {capacity.release();messages.sendRaw(player,"<aqua>Your configuration check is already running.</aqua>");return;}
        Runnable release=()->{if(working.remove(id,ticket))capacity.release();};
        try { scheduler.runAsync(()->{try{action.run();}finally{release.run();}},release); }
        catch(RuntimeException rejected){release.run();messages.sendRaw(player,"<orange>Configuration worker is busy. Please retry.</orange>");}
    }
    public void open(Player player) {
        if(!allowed(player)){messages.send(player,"error.no-permission");return;}
        Inventory source=MenuPresentation.currentInventory(messages, player);
        messages.sendRaw(player,"<aqua>Checking your configuration…</aqua>");
        work(player,()->{
            try {
                var baseline=configs.prepareReview();
                scheduler.runEntity(player,()->{
                    if(allowed(player)&&MenuPresentation.currentInventory(messages, player)==source) review(player,new Review(baseline),0);
                },()->{});
            }catch(RuntimeException failure){failure(player,source,failure);}
        });
    }
    private void review(Player player,Review review,int requested) {
        var changes=review.baseline.changes();var restart=review.baseline.restartRequired();
        int pages=Math.max(1,(changes.size()+SLOTS.size()-1)/SLOTS.size()),index=Math.max(0,Math.min(pages-1,requested));
        Page page=page(player,text("title","<title>Rᴇʟᴏᴀᴅ Cᴏɴғɪɢ</title>"));
        icon(page,4,Material.COMPASS,text("header-name","<heading>Rᴇᴠɪᴇᴡ Cʜᴀɴɢᴇs</heading>"),
                configs.file(FILE).getStringList("header-lore"),Map.of("count",changes.size(),"page",index+1,"pages",pages));
        for(int n=index*SLOTS.size();n<Math.min(changes.size(),(index+1)*SLOTS.size());n++) {
            String key=changes.get(n);boolean needsRestart=restart.contains(key);
            icon(page,SLOTS.get(n%SLOTS.size()),needsRestart?Material.ORANGE_CONCRETE:Material.PAPER,
                    needsRestart?"<orange>Rᴇsᴛᴀʀᴛ Rᴇǫᴜɪʀᴇᴅ</orange>":"<aqua>Aᴘᴘʟɪᴇs Lɪᴠᴇ</aqua>",
                    List.of("<body><path></body>",needsRestart?"<muted>This key waits for a full server restart.</muted>":"<muted>This key changes when you click Apply.</muted>"),Map.of("path",key));
        }
        if(changes.isEmpty())icon(page,22,Material.PAPER,text("unchanged-name","<aqua>Nᴏ Cʜᴀɴɢᴇs</aqua>"),configs.file(FILE).getStringList("unchanged-lore"),Map.of());
        button(page,47,Material.RED_CONCRETE,text("cancel-name","<red>Cᴀɴᴄᴇʟ</red>"),configs.file(FILE).getStringList("cancel-lore"),()->review.used.set(true));
        button(page,51,Material.LIME_CONCRETE,text("apply-name","<lime>Aᴘᴘʟʏ Rᴇʟᴏᴀᴅ</lime>"),configs.file(FILE).getStringList("apply-lore"),()->apply(player,review));
        if(index>0)button(page,45,Material.ARROW,"<aqua>← Pʀᴇᴠɪᴏᴜs</aqua>",List.of(),()->review(player,review,index-1));
        if(index+1<pages)button(page,53,Material.ARROW,"<aqua>Nᴇxᴛ →</aqua>",List.of(),()->review(player,review,index+1));
        show(player,page);
    }
    private void apply(Player player,Review review) {
        if(!allowed(player)||!review.used.compareAndSet(false,true))return;
        if(System.nanoTime()-review.expires>=0){problem(player,List.of("This review expired. Click Check Again to review current files."));return;}
        Inventory source=MenuPresentation.currentInventory(messages, player);
        messages.sendRaw(player,"<aqua>Backing up and applying the reviewed configuration…</aqua>");
        work(player,()->{
            try {
                if(!MenuTransitions.authorized(scheduler,player,"essentialsdx.admin.reload","essentialsdx.command.essentialsdx").join()||closed)
                    throw new ConfigurationException(List.of("Reload permission changed; no settings applied."));
                var result=configs.applyReviewedReload(review.baseline);modules.reload();
                scheduler.runEntity(player,()->{
                    if(!allowed(player))return;
                    messages.send(player,"general.reload-complete");
                    if(MenuPresentation.currentInventory(messages, player)!=source)return;
                    Page page=page(player,text("success-title","<title>Rᴇʟᴏᴀᴅ Cᴏᴍᴘʟᴇᴛᴇ</title>"));
                    icon(page,13,Material.LIME_CONCRETE,text("success-name","<lime>Sᴇᴛᴛɪɴɢs Aᴘᴘʟɪᴇᴅ</lime>"),
                            List.of("<body><count> reviewed settings.</body>","<muted>Backup created. Safe settings are active.</muted>"),Map.of("count",result.changes().size()));
                    if(!result.restartRequired().isEmpty())icon(page,31,Material.ORANGE_CONCRETE,"<orange>Fᴜʟʟ Rᴇsᴛᴀʀᴛ Nᴇᴇᴅᴇᴅ</orange>",
                            result.restartRequired().stream().map(key->"<orange>"+key+"</orange>").limit(12).toList(),Map.of());
                    button(page,49,Material.LIGHT_GRAY_DYE,"<muted>Cʟᴏsᴇ</muted>",List.of(),()->{});show(player,page);
                    messages.sound(player,"success",.5f,1.2f);
                },()->{});
            }catch(RuntimeException failure){failure(player,source,failure);}
        });
    }
    private void failure(Player player,Inventory source,RuntimeException failure) {
        List<String> errors=failure instanceof ConfigurationException invalid?invalid.problems():List.of("The operation was not confirmed. Check server storage/console, then try again.");
        logger.warning("Configuration review rejected: "+failure.getClass().getSimpleName());
        scheduler.runEntity(player,()->{if(allowed(player)&&MenuPresentation.currentInventory(messages, player)==source)problem(player,errors);},()->{});
    }
    private void problem(Player player,List<String> errors) {
        Page page=page(player,text("error-title","<title>Cᴏɴғɪɢ Nᴇᴇᴅs Aᴛᴛᴇɴᴛɪᴏɴ</title>"));
        icon(page,4,Material.RED_CONCRETE,text("error-name","<red>Nᴏ Cʜᴀɴɢᴇs Aᴘᴘʟɪᴇᴅ</red>"),List.of("<body>The previous working settings stay active.</body>"),Map.of());
        for(int i=0;i<Math.min(errors.size(),SLOTS.size());i++)icon(page,SLOTS.get(i),Material.PAPER,"<orange>Cʜᴇᴄᴋ Tʜɪs Fɪʟᴇ</orange>",List.of("<body><problem></body>"),Map.of("problem",errors.get(i)));
        button(page,47,Material.RED_CONCRETE,text("cancel-name","<red>Cᴀɴᴄᴇʟ</red>"),List.of(),()->{});
        button(page,51,Material.LIME_CONCRETE,text("retry-name","<lime>Cʜᴇᴄᴋ Aɢᴀɪɴ</lime>"),List.of("<muted>Review the current files again.</muted>"),()->open(player));show(player,page);
    }
    private String text(String key,String fallback){return configs.file(FILE).getString(key,fallback);}
    private Page page(Player player,String title){Page page=new Page(player.getUniqueId());page.inventory=MenuPresentation.create(messages, page,54,messages.menuLegacy(title,Map.of()), "reload");return page;}
    private void icon(Page page,int slot,Material material,String title,List<String> lore,Map<String,?> values){
        var item=new ItemStack(material);var meta=item.getItemMeta();meta.setDisplayName(messages.menuLegacy(title,values));
        meta.setLore(lore.stream().map(line->messages.menuLegacy(line,values)).toList());item.setItemMeta(meta);page.inventory.setItem(slot,item);
    }
    private void button(Page page,int slot,Material material,String title,List<String> lore,Runnable action){icon(page,slot,material,title,lore,Map.of());page.actions.put(slot,action);}
    private void show(Player player,Page page){
        MenuPresentation.open(messages,player,page.inventory,page.actions.keySet(),(slot,click)->select(player,page,slot,click));
        messages.sound(player,"menu-open",.35f,1.2f);
    }
    @EventHandler(priority=EventPriority.HIGHEST) public void click(InventoryClickEvent event){
        if(!(event.getView().getTopInventory().getHolder() instanceof Page page))return;
        boolean cancelled=event.isCancelled();event.setCancelled(true);
        if(!cancelled&&event.getWhoClicked() instanceof Player player)select(player,page,event.getRawSlot(),event.getClick());
    }
    private void select(Player player,Page page,int slot,ClickType click){
        if(page.pending||!page.owner.equals(player.getUniqueId())||click!=ClickType.LEFT||!allowed(player))return;
        Runnable action=page.actions.get(slot);if(action==null)return;page.pending=true;
        MenuTransitions.nextTick(messages, scheduler,player,page.inventory,()->{if(!allowed(player))return;MenuPresentation.close(messages, player);if(allowed(player))action.run();});
    }
    @EventHandler(priority=EventPriority.HIGHEST) public void drag(InventoryDragEvent event){if(event.getView().getTopInventory().getHolder() instanceof Page)event.setCancelled(true);}
    @Override public void close(){closed=true;}
}
