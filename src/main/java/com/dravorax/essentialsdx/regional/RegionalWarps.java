package com.dravorax.essentialsdx.regional;

import com.dravorax.essentialsdx.menu.MenuPresentation;

import com.dravora.multiregion.api.DravoraMultiRegionApi;
import com.dravora.multiregion.api.destination.*;
import com.dravora.multiregion.api.model.LogicalLocation;
import com.dravora.multiregion.api.player.FencedPlayerWrite;
import com.dravorax.essentialsdx.command.CommandContext;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.menu.*;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import com.dravorax.essentialsdx.warp.WarpMenuOptions;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.*;
import org.bukkit.*;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.inventory.*;
import org.bukkit.inventory.*;

/** Shared immutable library with one coalesced revision poll, never one query per
 * open menu. Permission and inventory access stay on each player's owner. */
final class RegionalWarps implements SavedDestinationProvider, Listener {
    private static final String CONFIG="modules/warps/config.yml", MENU=WarpMenuOptions.FILE;
    private static final UUID POLL=new UUID(0,3);
    private final DravoraMultiRegionApi api; private final RegionalSettings settings;
    private final ConfigurationManager configs; private final MessageService messages; private final PlatformScheduler scheduler;
    private final RegionalWarpStore store; private final PlayerWriteQueue writes; private final RegionalTravel travel; private final Runnable failed;
    private final AtomicReference<RegionalWarpStore.Snapshot> library;
    private final AtomicBoolean polling=new AtomicBoolean();
    private final ConcurrentMap<UUID,UUID> reads=new ConcurrentHashMap<>();
    private final ConcurrentMap<UUID,View> viewers=new ConcurrentHashMap<>();
    private volatile boolean closed,revisionRewound,cacheHealthy=true;

    RegionalWarps(DravoraMultiRegionApi api,RegionalSettings settings,ConfigurationManager configs,MessageService messages,
                  PlatformScheduler scheduler,RegionalWarpStore store,PlayerWriteQueue writes,RegionalTravel travel,Runnable failed) {
        this.api=api;this.settings=settings;this.configs=configs;this.messages=messages;this.scheduler=scheduler;
        this.store=store;this.writes=writes;this.travel=travel;this.failed=failed;
        library=new AtomicReference<>(store.snapshot());
    }
    @Override public CompletionStage<Optional<LogicalLocation>> resolve(UUID player,String name) {
        if(closed||revisionRewound)return CompletableFuture.failedFuture(new IllegalStateException("Warps provider unavailable"));
        return writes.submit(player,()->store.find(name).map(w->RegionalTravel.logical(w.point()))).whenComplete((v,e)->{if(e!=null)failed.run();});
    }
    @Override public CompletionStage<Collection<String>> list(UUID player) {
        if(closed||revisionRewound)return CompletableFuture.failedFuture(new IllegalStateException("Warps provider unavailable"));
        return writes.<Collection<String>>submit(player,()->store.snapshot().warps().stream().map(RegionalWarpStore.Warp::name).toList()).whenComplete((v,e)->{if(e!=null)failed.run();});
    }
    boolean selected(){return api.providers().selected(DestinationCapabilities.WARPS).filter(p->p==this).isPresent();}
    boolean unavailable(){return !cacheHealthy;}
    void poll() {
        if(closed||revisionRewound||!polling.compareAndSet(false,true))return;
        long previous=library.get().revision();
        writes.submit(POLL,()->store.changedSince(previous)).whenComplete((changed,error)->{
            try {
                if(closed)return;
                if(error!=null){cacheHealthy=false;failed.run();return;}
                cacheHealthy=true;
                if(changed.isEmpty())return;
                var snapshot=changed.get();
                if(snapshot.revision()<previous){revisionRewound=true;cacheHealthy=false;failed.run();return;}
                var old=library.getAndUpdate(current->snapshot.revision()>current.revision()?snapshot:current);
                if(snapshot.revision()<=old.revision())return;
                for(var view:viewers.values())if(view.refreshQueued.compareAndSet(false,true))scheduler.runEntity(view.actor,()->{
                    try {if(!closed&&viewers.get(view.owner)==view&&!view.used&&MenuPresentation.currentInventory(messages, view.actor)==view.inventory&&browser(view.actor))open(view.actor,view.page,false);}
                    finally{view.refreshQueued.set(false);}
                },()->{view.refreshQueued.set(false);viewers.remove(view.owner,view);});
            } finally {polling.set(false);}
        });
    }
    private boolean allowed(Player p,String command) {
        return available(p,command)&&p.hasPermission("essentialsdx.command."+(command.equals("warps")?"warp":command));
    }
    private boolean available(Player p,String command) {
        return !closed&&cacheHealthy&&p.isOnline()&&selected()
                &&configs.file(RegionalSettings.FILE).getBoolean("features.shared-warps",false)
                &&configs.file(CONFIG).getBoolean("enabled",true)&&configs.file(CONFIG).getBoolean("commands."+command,true)
                &&api.authority().currentWrite(p.getUniqueId()).filter(a->a.serverId().equals(settings.serverId())).isPresent();
    }
    private boolean browser(Player p){return allowed(p,"warp")||allowed(p,"warps");}
    private boolean authorize(Player p,String command){if(allowed(p,command))return true;messages.send(p,"general.feature-unavailable",Map.of("feature","Shared warps or your access"));return false;}
    boolean command(String command,CommandContext context) {
        context.player().ifPresent(p->{
            var args=context.arguments();
            switch(command) {
                case "warp","warps" -> {
                    if(args.length==0){if(!authorize(p,command))return;if(configs.file(CONFIG).getBoolean("open-menu-when-no-name",true))open(p,0,true);
                        else {var names=visible(p).stream().filter(w->WarpMenuOptions.allowed(p,w.name(),configs.file(MENU))).map(RegionalWarpStore.Warp::name).toList();messages.send(p,names.isEmpty()?"warps.empty":"warps.list",Map.of("warps",String.join(", ",names)));}}
                    else if(command.equals("warp")&&args.length==1)travel(p,args[0],null);
                    else usage(p,"/warp [name]");
                }
                case "setwarp" -> {if(args.length==1)reviewSet(p,args[0]);else usage(p,"/setwarp <name>");}
                case "delwarp" -> {if(args.length==1)reviewDelete(p,args[0]);else usage(p,"/delwarp <name>");}
                default -> usage(p,"/warp");
            }
        });return true;
    }
    List<String> complete(String command,CommandContext context) {
        if(command.equals("warps")||context.arguments().length>1||context.player().isEmpty())return List.of();var p=context.player().get();
        if(!allowed(p,command))return List.of();
        return library.get().warps().stream().filter(w->!command.equals("warp")||WarpMenuOptions.listed(w.name(),configs.file(MENU))&&WarpMenuOptions.allowed(p,w.name(),configs.file(MENU))).map(RegionalWarpStore.Warp::name).toList();
    }
    private List<RegionalWarpStore.Warp> visible(Player p) {
        var menu=configs.file(MENU);
        return library.get().warps().stream().filter(w->WarpMenuOptions.listed(w.name(),menu))
                .filter(w->!menu.getBoolean("hide-locked",true)||WarpMenuOptions.allowed(p,w.name(),menu))
                .sorted(Comparator.<RegionalWarpStore.Warp>comparingInt(w->menu.getInt(WarpMenuOptions.entry(w.name())+"order",0)).thenComparing(RegionalWarpStore.Warp::name)).toList();
    }
    private void open(Player p,int requested,boolean sound) {
        if(!browser(p))return;var menu=configs.file(MENU);var entries=visible(p);
        int size=Math.max(27,Math.min(54,menu.getInt("size",54)));size-=size%9;
        var controls=MenuSlots.controls(menu,size,Map.of("header",4,"previous",size-9,"refresh",size-7,"close",size-5,"next",size-1));
        var reserved=new HashSet<>(controls.values());for(int slot=size-9;slot<size;slot++)reserved.add(slot);
        var slots=MenuSlots.content(menu.getIntegerList("content-slots"),size,reserved);
        if(menu.getBoolean("center-small-menus",true)&&entries.size()<=3) {
            final int height=size;var centered=MenuSlots.centered(Math.max(1,entries.size()),size).stream().map(s->height>=36?s+9:s).filter(s->!reserved.contains(s)).toList();
            if(!centered.isEmpty())slots=centered;
        }
        int pages=Math.max(1,(entries.size()+slots.size()-1)/slots.size()),page=Math.max(0,Math.min(requested,pages-1));
        var values=Map.<String,Object>of("page",page+1,"pages",pages,"count",entries.size());
        var view=view(p,size,"title","<title>ᴡʜᴇʀᴇ ᴛᴏ? · ᴡᴀʀᴘs</title>",values,"browse",page);
        if(menu.getBoolean("fill-unused-slots",false)){var filler=MenuItems.configured(menu,"filler",Material.GRAY_STAINED_GLASS_PANE," ",List.of(),messages,Map.of());for(int i=0;i<size;i++)view.inventory.setItem(i,filler);}
        icon(view,controls.get("header"),"header",Material.COMPASS,"<aqua>ʏᴏᴜʀ ɴᴇxᴛ ᴀᴅᴠᴇɴᴛᴜʀᴇ</aqua>",List.of(),values);
        for(int n=0;n<slots.size()&&page*slots.size()+n<entries.size();n++) {
            var warp=entries.get(page*slots.size()+n);boolean unlocked=WarpMenuOptions.allowed(p,warp.name(),menu);String path=WarpMenuOptions.entry(warp.name());
            var render=new YamlConfiguration();render.set("entry-material",unlocked?menu.getString(path+"material",menu.getString("warp-material","ENDER_PEARL")):"GRAY_DYE");
            render.set("entry-texture",unlocked?menu.getString(path+"texture",menu.getString("entry-texture","")):"");
            render.set("entry-name",menu.getString(path+"name",menu.getString("entry-name","<aqua><destination></aqua>")));
            render.set("entry-lore",unlocked?(menu.isList(path+"lore")?menu.getStringList(path+"lore"):menu.getStringList("entry-lore")):List.of("<red>Permission required.</red>","<muted>Ask staff how to unlock this destination.</muted>"));
            int slot=slots.get(n);view.inventory.setItem(slot,MenuItems.configured(render,"entry",Material.ENDER_PEARL,"<aqua><destination></aqua>",List.of(),messages,values(warp)));
            if(unlocked)view.actions.put(slot,a->travel(a,warp.name(),warp.revision()));
        }
        if(entries.isEmpty())icon(view,size>=36?22:13,"empty",Material.MAP,"<aqua>ɴᴏ ᴅᴇsᴛɪɴᴀᴛɪᴏɴs ʏᴇᴛ</aqua>",List.of(),Map.of());
        if(page>0)button(view,controls.get("previous"),"previous",Material.ARROW,"<aqua>← ᴘʀᴇᴠɪᴏᴜs</aqua>",a->open(a,page-1,false));
        button(view,controls.get("close"),"close",Material.LIGHT_GRAY_DYE,"<muted>ᴄʟᴏsᴇ</muted>",player -> MenuPresentation.close(messages, player));
        if(page+1<pages)button(view,controls.get("next"),"next",Material.ARROW,"<aqua>ɴᴇxᴛ →</aqua>",a->open(a,page+1,false));
        if(menu.getBoolean("refresh-button",true))button(view,controls.get("refresh"),"refresh",Material.SUNFLOWER,"<aqua>ʀᴇғʀᴇsʜ ᴅᴇsᴛɪɴᴀᴛɪᴏɴs</aqua>",a->{open(a,page,false);poll();});
        show(p,view);viewers.put(view.owner,view);if(sound)messages.sound(p,"menu-open",.35f,1.1f);
    }
    private <T> void read(Player p,String command,Supplier<T> query,Consumer<T> apply) {
        read(p,()->allowed(p,command),query,apply);
    }
    private <T> void read(Player p,BooleanSupplier access,Supplier<T> query,Consumer<T> apply) {
        if(!access.getAsBoolean()){messages.send(p,"general.feature-unavailable",Map.of("feature","Shared warps or your access"));return;}
        UUID id=p.getUniqueId(),ticket=UUID.randomUUID();reads.put(id,ticket);
        long revision=configs.revision();var authority=api.authority().currentWrite(id);Inventory previous=MenuPresentation.currentInventory(messages, p);
        writes.submit(id,query).whenComplete((value,error)->scheduler.runEntity(p,()->{
            if(!reads.remove(id,ticket)||closed||!p.isOnline()||revision!=configs.revision()||MenuPresentation.currentInventory(messages, p)!=previous||!authority.equals(api.authority().currentWrite(id)))return;
            if(error!=null){failed.run();messages.send(p,"warps.save-failed");return;}
            if(access.getAsBoolean())apply.accept(value);else messages.send(p,"error.no-permission");
        },()->reads.remove(id,ticket)));
    }
    private void travel(Player p,String raw,UUID expected) {
        travel(p, raw, expected, null);
    }
    void hub(Player p, String name, BooleanSupplier hubAccess) {
        travel(p, name, null, Objects.requireNonNull(hubAccess));
    }
    private void travel(Player p,String raw,UUID expected,BooleanSupplier hubAccess) {
        final String name;try{name=RegionalHomeStore.normalize(raw);}catch(IllegalArgumentException e){messages.send(p,"warps.invalid-name");return;}
        boolean viaHub = hubAccess != null;
        BooleanSupplier access = viaHub ? () -> available(p, "warp") && hubAccess.getAsBoolean() : () -> allowed(p, "warp");
        read(p,access,()->store.find(name),found->{
            if(found.isEmpty()){messages.send(p,viaHub?"hub.missing":"warps.missing",Map.of("warp",name));return;}
            var warp=found.get();if(expected!=null&&!expected.equals(warp.revision())){changed(p);return;}
            if(!WarpMenuOptions.allowed(p,name,configs.file(MENU))){messages.send(p,"error.no-permission");return;}
            var initial=library.get();MenuPresentation.close(messages, p);
            BooleanSupplier ownerGuard = () -> access.getAsBoolean() && WarpMenuOptions.allowed(p,name,configs.file(MENU))
                    && (library.get()==initial || library.get().warps().stream().anyMatch(w->w.name().equals(name)&&w.revision().equals(warp.revision())));
            RegionalTravel.SavedSubmission submission = (player,operation,authority)->store.submitTravel(name,warp.revision(),player,operation,authority);
            if (viaHub) travel.hubWarp(p, warp.point(), ownerGuard, submission);
            else travel.warp(p, warp.point(), ownerGuard, submission);
        });
    }
    private void reviewSet(Player p,String raw) {
        if(!authorize(p,"setwarp"))return;final String name;try{name=RegionalHomeStore.normalize(raw);}catch(IllegalArgumentException e){messages.send(p,"warps.invalid-name");return;}
        final RegionalSettings.Point point;
        try{var at=p.getLocation();String world=settings.worlds().entrySet().stream().filter(e->e.getValue().equals(at.getWorld().getName())).map(Map.Entry::getKey).findFirst().orElseThrow();point=new RegionalSettings.Point(world,at.getX(),at.getY(),at.getZ(),at.getYaw(),at.getPitch());}
        catch(RuntimeException missing){travel.say(p,"unavailable","<red>Your managed world is unavailable.</red>");return;}
        if(point.y()!=Math.rint(point.y())){travel.say(p,"unsupported-surface","<red>Stand on a solid block before setting a warp.</red>");return;}
        read(p,"setwarp",()->store.find(name),found->review(p,name,found.map(RegionalWarpStore.Warp::revision).orElse(null),point));
    }
    private void reviewDelete(Player p,String raw) {
        final String name;try{name=RegionalHomeStore.normalize(raw);}catch(IllegalArgumentException e){messages.send(p,"warps.invalid-name");return;}
        read(p,"delwarp",()->store.find(name),found->{if(found.isEmpty())messages.send(p,"warps.missing",Map.of("warp",name));else review(p,name,found.get().revision(),null);});
    }
    private void review(Player p,String name,UUID expected,RegionalSettings.Point point) {
        String command=point==null?"delwarp":"setwarp";if(!authorize(p,command))return;
        var authority=api.authority().currentWrite(p.getUniqueId()).orElse(null);if(authority==null||!authority.serverId().equals(settings.serverId())){changed(p);return;}
        var edit=new RegionalWarpStore.Edit(UUID.randomUUID(),p.getUniqueId(),name,expected,point);
        var view=view(p,27,"confirm-title","<title>ᴄᴏɴғɪʀᴍ ᴡᴀʀᴘ ᴄʜᴀɴɢᴇ</title>",Map.of(),command,0);
        var details=new HashMap<String,Object>();details.put("destination",name);if(point!=null)details.putAll(values(new RegionalWarpStore.Warp(name,expected,point)));
        icon(view,13,point==null?"delete-review":"set-review",Material.PAPER,"<body><destination></body>",List.of(),details);
        button(view,11,"cancel",Material.ARROW,"<aqua>← ɢᴏ ʙᴀᴄᴋ</aqua>",a->{if(browser(a))open(a,0,false);else MenuPresentation.close(messages, a);});
        button(view,15,point==null?"delete-confirm":"confirm",point==null?Material.RED_CONCRETE:Material.LIME_CONCRETE,point==null?"<red>ᴅᴇʟᴇᴛᴇ ᴡᴀʀᴘ</red>":"<lime>ᴄᴏɴғɪʀᴍ</lime>",a->apply(a,view,edit,authority,command));show(p,view);
    }
    private void apply(Player p,View view,RegionalWarpStore.Edit edit,FencedPlayerWrite authority,String command) {
        if(!allowed(p,command)||!api.authority().currentWrite(view.owner).filter(authority::equals).isPresent()){changed(p);return;}
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(1);
        icon(view,15,"saving",Material.CLOCK,"<aqua>sᴀᴠɪɴɢ…</aqua>",List.of("<muted>Please wait for confirmation.</muted>"),Map.of());
        writes.submit(view.owner,()->{if(System.nanoTime()-deadline>=0||!selected()||!api.authority().currentWrite(view.owner).filter(authority::equals).isPresent())throw new IllegalStateException("Warp authority changed");return store.apply(edit,authority);})
            .whenComplete((result,error)->{if(error==null)poll();scheduler.runEntity(p,()->{
                if(error!=null){failed.run();messages.send(p,"warps.save-failed");}
                else switch(result){case SAVED->messages.send(p,"warps.set",Map.of("warp",edit.name()));case DELETED->messages.send(p,"warps.deleted",Map.of("warp",edit.name()));case STALE->changed(p);case LIMIT->tell(p,"capacity","<red>The shared warp library is full. Ask an owner to remove an unused warp.</red>");}
                if(MenuPresentation.currentInventory(messages, p)==view.inventory){if(browser(p))open(p,0,false);else MenuPresentation.close(messages, p);}
            },()->{});});
    }
    void retire(UUID id){reads.remove(id);viewers.remove(id);}
    void close(){closed=true;reads.clear();viewers.clear();}
    private void changed(Player p){tell(p,"changed","<red>Warp, access or settings changed. Reopen /warps.</red>");}
    private void tell(Player p,String key,String fallback){messages.sendRaw(p,configs.file(MENU).getString("messages."+key,fallback));}
    private void usage(Player p,String usage){messages.send(p,"error.invalid-arguments",Map.of("usage",usage));}
    private static Map<String,Object> values(RegionalWarpStore.Warp w){var p=w.point();return Map.of("destination",w.name(),"world",p.worldId(),"x",p.x(),"y",p.y(),"z",p.z());}
    private View view(Player p,int size,String key,String fallback,Map<String,?> values,String command,int page){var v=new View(p,configs.revision(),command,page);v.inventory=MenuPresentation.create(messages, v,size,messages.menuLegacy(configs.file(MENU).getString(key,fallback),values), "regional-warps-" + (key.equals("title") ? "browser" : key.replace("-title", "")));return v;}
    private void icon(View v,int slot,String key,Material material,String name,List<String> lore,Map<String,?> values){v.inventory.setItem(slot,MenuItems.configured(configs.file(MENU),key,material,name,lore,messages,values));}
    private void button(View v,int slot,String key,Material material,String name,Consumer<Player> action){icon(v,slot,key,material,name,List.of(),Map.of());v.actions.put(slot,action);}
    @EventHandler(priority=EventPriority.HIGHEST) public void click(InventoryClickEvent e){
        if(!(e.getView().getTopInventory().getHolder() instanceof View view))return;boolean cancelled=e.isCancelled();e.setCancelled(true);
        if(!cancelled&&e.getWhoClicked() instanceof Player p)select(p,view,e.getRawSlot(),e.getClick());
    }
    private void show(Player player,View view){
        MenuPresentation.open(messages,player,view.inventory,view.actions.keySet(),Map.of(),null,(slot,click)->select(player,view,slot,click),()->viewers.remove(view.owner,view));
    }
    private void select(Player p,View view,int slot,ClickType click){
        if(view.used||!view.owner.equals(p.getUniqueId())||view.revision!=configs.revision()
                ||(click!=ClickType.LEFT&&click!=ClickType.RIGHT)||!(view.command.equals("browse")?browser(p):allowed(p,view.command)))return;
        var action=view.actions.get(slot);if(action==null)return;view.used=true;
        scheduler.runEntity(p,()->{if(!closed&&view.revision==configs.revision()&&MenuPresentation.currentInventory(messages, p)==view.inventory&&(view.command.equals("browse")?browser(p):allowed(p,view.command)))action.accept(p);},()->{});
    }
    @EventHandler(priority=EventPriority.HIGHEST) public void drag(InventoryDragEvent e){if(e.getView().getTopInventory().getHolder() instanceof View)e.setCancelled(true);}
    @EventHandler public void closed(InventoryCloseEvent e){if(e.getInventory().getHolder() instanceof View view)viewers.remove(view.owner,view);}
    static final class View implements InventoryHolder {
        final Player actor;final UUID owner;final long revision;final String command;final int page;
        final Map<Integer,Consumer<Player>> actions=new HashMap<>();final AtomicBoolean refreshQueued=new AtomicBoolean();Inventory inventory;boolean used;
        View(Player actor,long revision,String command,int page){this.actor=actor;this.owner=actor.getUniqueId();this.revision=revision;this.command=command;this.page=page;}
        @Override public Inventory getInventory(){return inventory;}
    }
}
