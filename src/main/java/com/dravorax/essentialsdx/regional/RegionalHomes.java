package com.dravorax.essentialsdx.regional;

import com.dravora.multiregion.api.DravoraMultiRegionApi;
import com.dravora.multiregion.api.destination.SavedDestinationProvider;
import com.dravora.multiregion.api.destination.DestinationCapabilities;
import com.dravora.multiregion.api.model.LogicalLocation;
import com.dravora.multiregion.api.player.FencedPlayerWrite;
import com.dravorax.essentialsdx.command.CommandContext;
import com.dravorax.essentialsdx.config.ConfigurationManager;
import com.dravorax.essentialsdx.home.HomeIcons;
import com.dravorax.essentialsdx.menu.*;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.*;
import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.inventory.*;
import org.bukkit.inventory.*;

/** Shared/fenced regional homes. Bukkit and permissions stay on the owner;
 * immutable rows cross callbacks. Capture shares the same bounded write gate. */
final class RegionalHomes implements SavedDestinationProvider, Listener {
    private static final String CONFIG="modules/homes/config.yml", MENU="modules/homes/menu.yml";
    private final DravoraMultiRegionApi api; private final RegionalSettings settings;
    private final ConfigurationManager configs; private final MessageService messages; private final PlatformScheduler scheduler;
    private final RegionalHomeStore store; private final PlayerWriteQueue writes; private final RegionalTravel travel; private final Runnable failed;
    private final ConcurrentMap<UUID,UUID> reads=new ConcurrentHashMap<>();
    private final ConcurrentMap<UUID,AtomicLong> epochs=new ConcurrentHashMap<>();
    private volatile boolean closed;
    RegionalHomes(DravoraMultiRegionApi api,RegionalSettings settings,ConfigurationManager configs,MessageService messages,
                  PlatformScheduler scheduler,RegionalHomeStore store,PlayerWriteQueue writes,RegionalTravel travel,Runnable failed) {
        this.api=api;this.settings=settings;this.configs=configs;this.messages=messages;this.scheduler=scheduler;this.store=store;this.writes=writes;this.travel=travel;this.failed=failed;
    }
    @Override public CompletionStage<Optional<LogicalLocation>> resolve(UUID player,String name) {
        if(closed)return CompletableFuture.failedFuture(new IllegalStateException("Homes provider stopped"));
        return writes.submit(player,()->store.find(player,name).map(home->RegionalTravel.logical(home.point()))).whenComplete((v,e)->{if(e!=null)failed.run();});
    }
    @Override public CompletionStage<Collection<String>> list(UUID player) {
        if(closed)return CompletableFuture.failedFuture(new IllegalStateException("Homes provider stopped"));
        return writes.<Collection<String>>submit(player,()->store.list(player).stream().map(RegionalHomeStore.Home::name).toList()).whenComplete((v,e)->{if(e!=null)failed.run();});
    }
    boolean command(String command,CommandContext context) {
        context.player().ifPresent(player->{
            var args=context.arguments();String action=command;
            if(action.equals("home")&&args.length>=2) {
                if (args[0].equalsIgnoreCase("edit")) {
                    if (args.length == 2) readEditor(player, args[1], null);
                    else usage(player, "/home edit <home>");
                    return;
                }
                if (args[0].equalsIgnoreCase("icon")) {
                    readEditor(player, args[1], String.join(" ", Arrays.copyOfRange(args, 2, args.length)));
                    return;
                }
                String nested=switch(args[0].toLowerCase(Locale.ROOT)){case "set"->"sethome";case "delete","remove"->"delhome";case "rename"->"renamehome";default->"";};
                if(!nested.isEmpty()){action=nested;args=Arrays.copyOfRange(args,1,args.length);}
            }
            switch(action) {
                case "home","homes" -> {
                    if(args.length==0){
                        if(configs.file(CONFIG).getBoolean("open-menu-when-no-name",true))open(player,0);
                        else {boolean singleTravel=action.equals("home");read(player,action,()->store.list(player.getUniqueId()),available->{
                            if(available.isEmpty())messages.send(player,"homes.empty");
                            else if(singleTravel&&available.size()==1)travel(player,available.getFirst().name(),available.getFirst().revision());
                            else messages.send(player,"homes.list",Map.of("homes",String.join(", ",available.stream().map(RegionalHomeStore.Home::name).toList())));
                        });}
                    }else if(action.equals("home")&&args.length==1)travel(player,args[0],null);else usage(player,"/home [name]");
                }
                case "sethome" -> {if(args.length<=1)reviewSet(player,args.length==0?"home":args[0]);else usage(player,"/sethome [name]");}
                case "delhome" -> {if(args.length==1)readReview(player,"delhome",args[0],null);else usage(player,"/delhome <name>");}
                case "renamehome" -> {if(args.length==2)readReview(player,"renamehome",args[0],args[1]);else usage(player,"/renamehome <old> <new>");}
                default -> usage(player,"/homes");
            }
        });return true;
    }
    private void usage(Player p,String usage){messages.send(p,"error.invalid-arguments",Map.of("usage",usage));}
    private boolean allowed(Player p,String command) {
        String permission=command.equals("homes")?"home":command;
        return !closed&&p.isOnline()&&selected()&&configs.file(RegionalSettings.FILE).getBoolean("features.shared-homes",false)
                &&configs.file(CONFIG).getBoolean("enabled",true)&&configs.file(CONFIG).getBoolean("commands."+command,true)
                &&p.hasPermission("essentialsdx.command."+permission)
                &&api.authority().currentWrite(p.getUniqueId()).filter(a->a.serverId().equals(settings.serverId())).isPresent();
    }
    boolean selected(){return api.providers().selected(DestinationCapabilities.HOMES).filter(provider->provider==this).isPresent();}
    private boolean browser(Player p){return allowed(p,"home")||allowed(p,"homes");}
    private boolean authorize(Player p,String cmd){if(allowed(p,cmd))return true;if(!selected())messages.send(p,"general.feature-unavailable",Map.of("feature","Shared homes"));else messages.send(p,"error.no-permission");return false;}
    int limit(Player p) {
        if(p.hasPermission("essentialsdx.homes.unlimited"))return RegionalHomeStore.MAX_HOMES;
        int maximum=Math.max(1,Math.min(100,configs.file("config.yml").getInt("homes.maximum-configurable-limit",100)));
        for(int n=maximum;n>0;n--)if(p.hasPermission("essentialsdx.homes.limit."+n))return n;
        return Math.max(0,Math.min(maximum,configs.file("config.yml").getInt("homes.default-limit",5)));
    }
    private <T> void read(Player p,String cmd,Supplier<T> query,Consumer<T> apply) {
        if(cmd.equals("browse")){if(!browser(p)){if(!selected())messages.send(p,"general.feature-unavailable",Map.of("feature","Shared homes"));else messages.send(p,"error.no-permission");return;}}
        else if(!authorize(p,cmd))return;
        UUID id=p.getUniqueId(),ticket=UUID.randomUUID();reads.put(id,ticket);
        long revision=configs.revision();var authority=api.authority().currentWrite(id);Inventory previous=MenuPresentation.currentInventory(messages, p);
        View view = previous != null && previous.getHolder() instanceof View screen ? screen : null;
        if (view != null) view.reading = true;
        writes.submit(id,query).whenComplete((value,error)->scheduler.runEntity(p,()->{
            if(!reads.remove(id,ticket))return;
            if(view!=null)view.reading=false;
            if(closed||!p.isOnline()||revision!=configs.revision()||MenuPresentation.currentInventory(messages, p)!=previous
                    ||!authority.equals(api.authority().currentWrite(id)))return;
            if(error!=null){failed.run();messages.send(p,"homes.save-failed");return;}
            if(cmd.equals("browse")?browser(p):allowed(p,cmd))apply.accept(value);else messages.send(p,"error.no-permission");
        },()->reads.remove(id,ticket)));
    }
    private void open(Player p,int requested) {
        open(p, requested, false);
    }
    private void open(Player p,int requested,boolean editing) {
        read(p,"browse",()->store.list(p.getUniqueId()),homes->{
            int limit=limit(p);boolean unlimited=p.hasPermission("essentialsdx.homes.unlimited");
            int count=editing ? homes.size() : Math.min(RegionalHomeStore.MAX_HOMES,HomeMenuLayout.visibleCount(homes.size(),unlimited?Integer.MAX_VALUE:limit,Math.clamp(Math.max(configs.file(MENU).getInt("unlimited-visible-slots",5),configs.file("config.yml").getInt("homes.default-limit",5)),1,100)));
            int size=Math.max(36,Math.min(54,configs.file(MENU).getInt("size",36)));size-=size%9;
            var controls=MenuSlots.controls(configs.file(MENU),size,Map.of("info",4,"previous",27,"close",31,"next",35));
            var pairs=HomeMenuLayout.pairs(configs.file(MENU).getIntegerList("home-slots"),size,Math.max(1,Math.min(7,count)),new HashSet<>(controls.values()));
            if(pairs.isEmpty()){tell(p,"layout-error","<red>No usable home slots. Ask an owner to check home-slots.</red>",Map.of());return;}
            int pages=Math.max(1,(count+pairs.size()-1)/pairs.size()),page=Math.max(0,Math.min(requested,pages-1));
            var values=Map.<String,Object>of("count",homes.size(),"limit",limit,"page",page+1,"pages",pages);
            var menuConfig = configs.file(MENU);
            boolean dialog = MenuPresentation.usesDialog(messages, "homes-browser");
            View view=view(p,size,editing ? "edit-homes-title" : "title",
                    editing ? "<body>Eᴅɪᴛ Hᴏᴍᴇs</body>" : "<title>ʜᴏᴍᴇs</title>", values, "browse", "homes-browser");
            if (editing) {
                button(view, controls.get("info"), "edit-homes-back", Material.ARROW, "<body>Bᴀᴄᴋ ᴛᴏ Hᴏᴍᴇs</body>", a -> open(a, 0));
            } else if (!homes.isEmpty() && dialog) {
                button(view, controls.get("info"), "edit-homes", Material.NAME_TAG, "<body>Eᴅɪᴛ Hᴏᴍᴇs</body>", a -> open(a, 0, true));
            } else {
                icon(view,controls.get("info"),"info",Material.LIGHT_BLUE_BANNER,"<aqua>ʏᴏᴜʀ ʜᴏᴍᴇs</aqua>",List.of("<muted>Saved <count> / <limit> · Page <page>/<pages></muted>"),values);
            }
            var used=new HashSet<String>();homes.forEach(home->used.add(home.name()));var empty=new ArrayList<String>();
            for(int n=1;empty.size()<Math.max(0,count-homes.size());n++)if(used.add("home"+n))empty.add("home"+n);
            for(int i=0;i<pairs.size()&&page*pairs.size()+i<count;i++) {
                int index=page*pairs.size()+i;var pair=pairs.get(i);boolean saved=index<homes.size();
                var home=saved?homes.get(index):null;String name=saved?home.name():empty.get(index-homes.size());
                var card=new HashMap<String,Object>();card.put("destination",name);card.put("slot",index+1);if(saved)card.putAll(location(home.point()));
                String key = !saved ? "empty" : editing ? "edit-entry" : dialog ? "dialog-entry" : "entry";
                var hints = editing ? List.of("<muted>Rename, change the icon or remove this home.</muted>")
                        : dialog ? List.of("<action>Travel to this home</action>", "<muted>Use Edit Homes to make changes.</muted>")
                        : List.of("<action>Left click to travel</action>", "<muted>Right click to edit</muted>");
                view.inventory.setItem(pair.home(), MenuItems.configured(menuConfig, key, saved ? "entry" : "empty",
                        saved ? Material.CYAN_BED : Material.GRAY_BED,
                        saved ? menuConfig.getString("entry-name","<body><destination></body>") : "<muted>ʜᴏᴍᴇ <slot></muted>",
                        saved ? hints : List.of(), messages, card,
                        saved ? HomeIcons.displayed(menuConfig, home.icon()) : null));
                if (saved) {
                    view.actions.put(pair.home(), (actor,right) -> {
                        if (editing || right) manage(actor, home); else travel(actor,name,home.revision());
                    });
                    if (editing) continue;
                    view.dialogHiddenSlots.add(pair.manage());
                }
                icon(view,pair.manage(),saved?"remove":"create",saved?Material.RED_DYE:Material.LIME_DYE,saved?"<red>ʀᴇᴍᴏᴠᴇ <destination></red>":"<lime>sᴇᴛ ʜᴏᴍᴇ <slot></lime>",List.of(),card);
                if(saved)view.actions.put(pair.manage(),(actor,right)->{if(right)manage(actor,home);else review(actor,RegionalHomeStore.Action.DELETE,home,null,null);});
                else view.actions.put(pair.manage(),(actor,right)->reviewSet(actor,name));
            }
            view.dialogFacts = count == 0 ? List.of(13) : List.of();
            if(count==0)icon(view,13,"no-slots",Material.GRAY_BED,"<muted>ɴᴏ ʜᴏᴍᴇ sʟᴏᴛs</muted>",List.of("<muted>Ask an owner about your home allowance.</muted>"),Map.of());
            if(page>0)button(view,controls.get("previous"),"previous",Material.ARROW,"<aqua>← ᴘʀᴇᴠɪᴏᴜs</aqua>",a->open(a,page-1,editing));
            button(view,controls.get("close"),"close",Material.LIGHT_GRAY_DYE,"<muted>ᴄʟᴏsᴇ</muted>",a->MenuPresentation.close(messages,a));
            if(page+1<pages)button(view,controls.get("next"),"next",Material.ARROW,"<aqua>ɴᴇxᴛ →</aqua>",a->open(a,page+1,editing));show(p,view);
        });
    }
    private void travel(Player p,String raw,UUID expected) {
        final String name;try{name=RegionalHomeStore.normalize(raw);}catch(IllegalArgumentException e){messages.send(p,"homes.invalid-name");return;}
        read(p,"home",()->store.find(p.getUniqueId(),name),home->{
            if(home.isEmpty()){messages.send(p,"homes.missing",Map.of("home",name));return;}
            var value=home.get();if(expected!=null&&!expected.equals(value.revision())){changed(p);return;}
            var epoch=epochs.computeIfAbsent(p.getUniqueId(),ignored->new AtomicLong());long version=epoch.get();
            MenuPresentation.close(messages, p);travel.home(p,value.point(),()->store.matches(p.getUniqueId(),name,value.revision()),()->epoch.get()==version&&selected());
        });
    }
    private void reviewSet(Player p,String raw) {
        if(!authorize(p,"sethome"))return;final String name;final RegionalSettings.Point point;
        try {
            name=RegionalHomeStore.normalize(raw);var at=p.getLocation();String folder=at.getWorld().getName();
            String world=settings.worlds().entrySet().stream().filter(e->e.getValue().equals(folder)).map(Map.Entry::getKey).findFirst().orElseThrow();
            if(configs.file(CONFIG).getStringList("disabled-worlds").stream().anyMatch(w->w.equalsIgnoreCase(folder)||w.equalsIgnoreCase(world))) {messages.send(p,"general.feature-unavailable",Map.of("feature","Homes in this world"));return;}
            point=new RegionalSettings.Point(world,at.getX(),at.getY(),at.getZ(),at.getYaw(),at.getPitch());
            if(point.y()!=Math.rint(point.y())){travel.say(p,"unsupported-surface","<red>Stand on a solid block before setting a home.</red>");return;}
        } catch(IllegalArgumentException e){messages.send(p,"homes.invalid-name");return;}
        catch(RuntimeException unavailable){travel.say(p,"unavailable","<red>Your managed world is unavailable.</red>");return;}
        read(p,"sethome",()->store.find(p.getUniqueId(),name),home->review(p,RegionalHomeStore.Action.SET,home.orElse(new RegionalHomeStore.Home(name,null,point)),null,point));
    }
    private void readReview(Player p,String command,String raw,String replacement) {
        final String name,next;try{name=RegionalHomeStore.normalize(raw);next=replacement==null?null:RegionalHomeStore.normalize(replacement);}catch(IllegalArgumentException e){messages.send(p,"homes.invalid-name");return;}
        read(p,command,()->store.find(p.getUniqueId(),name),home->{if(home.isEmpty())messages.send(p,"homes.missing",Map.of("home",name));else review(p,command.equals("delhome")?RegionalHomeStore.Action.DELETE:RegionalHomeStore.Action.RENAME,home.get(),next,null);});
    }
    private void review(Player p,RegionalHomeStore.Action action,RegionalHomeStore.Home home,String replacement,RegionalSettings.Point point) {
        String cmd=switch(action){
            case SET->"sethome";case DELETE->"delhome";case RENAME->"renamehome";
            case ICON->throw new IllegalArgumentException("Home icons are chosen through the icon picker");
        };if(!authorize(p,cmd))return;
        var authority=api.authority().currentWrite(p.getUniqueId()).orElse(null);if(authority==null||!authority.serverId().equals(settings.serverId())){changed(p);return;}
        var edit=new RegionalHomeStore.Edit(UUID.randomUUID(),p.getUniqueId(),action,home.name(),replacement,home.revision(),point);
        var values=new HashMap<String,Object>();values.put("destination",home.name());if(replacement!=null)values.put("replacement",replacement);values.putAll(location(point==null?home.point():point));
        View view=view(p,27,"confirm-title","<title>ᴄᴏɴғɪʀᴍ ʜᴏᴍᴇ ᴄʜᴀɴɢᴇ</title>",values,cmd);
        String key=action==RegionalHomeStore.Action.SET?"set":action==RegionalHomeStore.Action.DELETE?"delete":"rename";
        icon(view,13,key+"-review",Material.PAPER,"<body><destination></body>",List.of(),values);
        button(view,11,"cancel",Material.ARROW,"<aqua>← ɢᴏ ʙᴀᴄᴋ</aqua>",a->{if(browser(a))open(a,0);else MenuPresentation.close(messages, a);});
        button(view,15,action==RegionalHomeStore.Action.DELETE?"delete-confirm":"confirm",action==RegionalHomeStore.Action.DELETE?Material.RED_DYE:Material.LIME_DYE,action==RegionalHomeStore.Action.DELETE?"<red>ᴅᴇʟᴇᴛᴇ ʜᴏᴍᴇ</red>":"<lime>ᴄᴏɴғɪʀᴍ</lime>",a->apply(a,view,edit,authority,cmd));show(p,view);
    }
    private void apply(Player p,View view,RegionalHomeStore.Edit edit,FencedPlayerWrite authority,String command) {
        boolean iconChange = edit.action() == RegionalHomeStore.Action.ICON;
        if (!(iconChange ? browser(p) && HomeIcons.canChange(configs.file(MENU), p) : allowed(p,command))
                || !api.authority().currentWrite(p.getUniqueId()).filter(authority::equals).isPresent()) {
            changed(p);
            if (MenuPresentation.currentInventory(messages, p) == view.inventory) MenuPresentation.close(messages, p);
            return;
        }
        UUID owner = p.getUniqueId();
        int limit=limit(p);long expires=System.nanoTime()+TimeUnit.SECONDS.toNanos(1);var epoch=epochs.computeIfAbsent(owner,ignored->new AtomicLong());
        view.pending = true;
        icon(view,iconChange ? 4 : 15,"saving",Material.CLOCK,"<aqua>sᴀᴠɪɴɢ…</aqua>",List.of("<muted>Please wait for confirmation.</muted>"),Map.of());
        writes.submit(owner,()->{
            if (configs.revision() != view.revision) return RegionalHomeStore.Result.STALE;
            if(System.nanoTime()-expires>=0||!selected()||!api.authority().currentWrite(owner).filter(authority::equals).isPresent())throw new IllegalStateException("Home authority expired");
            var result=store.apply(edit,authority,limit);if(result==RegionalHomeStore.Result.SAVED||result==RegionalHomeStore.Result.DELETED||result==RegionalHomeStore.Result.RENAMED||result==RegionalHomeStore.Result.ICON_SAVED)epoch.incrementAndGet();return result;
        }).whenComplete((result,error)->scheduler.runEntity(p,()->{
            view.pending = false;
            if(error!=null){failed.run();messages.send(p,"homes.save-failed");}
            else switch(result){
                case SAVED -> messages.send(p,"homes.set",Map.of("home",edit.name()));
                case DELETED -> messages.send(p,"homes.deleted",Map.of("home",edit.name()));
                case RENAMED -> tell(p,"renamed","<lime>Home renamed to <replacement>.</lime>",Map.of("replacement",edit.replacement()));
                case ICON_SAVED -> tell(p,"icon-saved","<lime>Icon updated for <body><destination></body>.</lime>",Map.of("destination",edit.name()));
                case LIMIT -> messages.send(p,"homes.limit",Map.of("limit",limit));
                case CONFLICT,STALE -> changed(p);
            }
            if (MenuPresentation.currentInventory(messages, p) == view.inventory) {
                MenuPresentation.close(messages, p);
                if (browser(p)) open(p, 0);
            }
        },()->{}));
    }
    private void readEditor(Player player, String raw, String query) {
        if (query != null && !HomeIcons.canChange(configs.file(MENU), player)) {
            messages.send(player, "error.no-permission"); return;
        }
        final String name;
        try { name = RegionalHomeStore.normalize(raw); }
        catch (IllegalArgumentException invalid) { messages.send(player, "homes.invalid-name"); return; }
        UUID owner = player.getUniqueId();
        read(player, "browse", () -> store.find(owner, name), found -> found.ifPresentOrElse(home -> {
            if (query == null) manage(player, home);
            else iconPicker(player, home, query);
        }, () -> messages.send(player, "homes.missing", Map.of("home", name))));
    }

    private void manage(Player player, RegionalHomeStore.Home home) {
        var config = configs.file(MENU);
        var values = Map.of("destination", home.name());
        View view = view(player, 27, "manage-title", "<title>Hᴏᴍᴇ Oᴘᴛɪᴏɴs · <destination></title>", values, "browse");
        if (allowed(player, "home")) {
            view.inventory.setItem(4, MenuItems.configured(config, "travel", Material.CYAN_BED,
                    "<action>Tʀᴀᴠᴇʟ</action>", List.of(), messages, values, HomeIcons.displayed(config, home.icon())));
            view.actions.put(4, (p, ignored) -> travel(p, home.name(), home.revision()));
        }
        if (allowed(player, "renamehome")) {
            button(view, 11, "rename", Material.NAME_TAG, "<body>Rᴇɴᴀᴍᴇ</body>", p -> {
                if (!authorize(p, "renamehome")) return;
                if (MenuPresentation.prompt(messages, p,
                        messages.menuLegacy(config.getString("rename-dialog-title", "<title>Rᴇɴᴀᴍᴇ · <destination></title>"), values),
                        config.getString("rename-dialog-field", "New home name"),
                        config.getString("rename-dialog-submit", "Review name"), 32,
                        replacement -> reviewName(p, home, replacement))) return;
                MenuPresentation.close(messages, p);
                tell(p, "rename-hint", "<click:suggest_command:'/renamehome <destination> '><body>Click to type the new name.</body></click>", values);
            });
        }
        if (HomeIcons.canChange(config, player)) {
            button(view, 13, "change-icon", Material.ITEM_FRAME, "<aqua>Cʜᴀɴɢᴇ Iᴄᴏɴ</aqua>", p -> iconPicker(p, home, ""));
        }
        if (allowed(player, "delhome")) {
            icon(view, 15, "remove", Material.RED_DYE, "<red>Rᴇᴍᴏᴠᴇ</red>", List.of(), values);
            view.actions.put(15, (p, ignored) -> review(p, RegionalHomeStore.Action.DELETE, home, null, null));
        }
        button(view, 22, "back", Material.ARROW, "<aqua>← Bᴀᴄᴋ</aqua>", p -> open(p, 0));
        show(player, view);
    }
    private void reviewName(Player player, RegionalHomeStore.Home expected, String replacement) {
        final String name;
        try { name = RegionalHomeStore.normalize(replacement); }
        catch (IllegalArgumentException invalid) { messages.send(player, "homes.invalid-name"); return; }
        if (expected.name().equals(name)) { messages.send(player, "homes.invalid-name"); return; }
        read(player, "renamehome", () -> store.find(player.getUniqueId(), expected.name()), found -> {
            if (found.isEmpty() || !found.get().revision().equals(expected.revision())) { changed(player); return; }
            review(player, RegionalHomeStore.Action.RENAME, found.get(), name, null);
        });
    }

    private void iconPicker(Player player, RegionalHomeStore.Home home, String query) {
        iconPicker(player, home, query, 0);
    }

    private void iconPicker(Player player, RegionalHomeStore.Home home, String query, int page) {
        var config = configs.file(MENU);
        if (!browser(player) || !HomeIcons.canChange(config, player)) { messages.send(player, "error.no-permission"); return; }
        var authority = api.authority().currentWrite(player.getUniqueId()).orElse(null);
        if (authority == null || !authority.serverId().equals(settings.serverId())) { changed(player); return; }
        if (MenuPresentation.usesDialog(messages, "homes-icon-picker")) {
            View grid = view(player, 27, "icon-grid-title", "<title>Choose a Home Icon · <destination></title>",
                    Map.of("destination", home.name()), "browse", "homes-icon-picker");
            if (HomeIconGrid.open(messages, player, grid.inventory, config, query,
                    search -> iconGridAction(player, grid, authority, () -> iconPicker(player, home, search)),
                    choice -> iconGridAction(player, grid, authority, () -> saveIcon(player, grid, home, authority, choice)),
                    () -> iconGridAction(player, grid, authority, () -> manage(player, home)))) {
                messages.sound(player, "menu-open", .35f, 1.1f);
                return;
            }
        }
        int desired = config.getInt("home-icons.inventory-page-size", 28);
        var results = HomeIcons.search(config, query, page, desired);
        View view = view(player, 54, "icon-picker-title", "<title>Home icon · <destination> · <page>/<pages></title>",
                Map.of("destination", home.name(), "page", results.page() + 1, "pages", results.pages()), "browse");
        var choices = results.choices();
        if (choices.isEmpty() && query != null && !query.isBlank()) {
            icon(view, 2, "icon-no-results", Material.PAPER, "<muted>Nᴏ ᴍᴀᴛᴄʜɪɴɢ ɪᴛᴇᴍs</muted>",
                    List.of("<muted>Try a shorter search or an exact Minecraft item ID.</muted>"), Map.of());
        }
        for (int index = 0; index < choices.size(); index++) {
            Material choice = choices.get(index);
            int slot = HomeIcons.slot(index);
            view.inventory.setItem(slot, MenuItems.configured(config, "icon-choice", choice, "<body><item></body>",
                    List.of("<muted>Click to display this item for your home.</muted>"), messages,
                    Map.of("item", com.dravorax.essentialsdx.messaging.SmallCaps.text(HomeIcons.label(choice))), choice));
            view.actions.put(slot, (p, ignored) -> saveIcon(p, view, home, authority, choice));
        }
        button(view, 0, "back", Material.ARROW, "<aqua>← Bᴀᴄᴋ</aqua>", p -> manage(p, home));
        if (HomeIcons.anyItem(config)) {
            button(view, 4, "icon-search", Material.SPYGLASS, "<body>Sᴇᴀʀᴄʜ Iᴛᴇᴍs</body>", p -> {
                if (!browser(p) || !HomeIcons.canChange(configs.file(MENU), p)) {
                    messages.send(p, "error.no-permission"); return;
                }
                MenuPresentation.close(messages, p);
                tell(p, "icon-search-hint", "<click:suggest_command:'/home icon <destination> '><body>Click to type an item name.</body></click>", Map.of("destination", home.name()));
            });
        }
        if (home.icon() != null) {
            button(view, 8, "reset-icon", Material.LIGHT_GRAY_DYE, "<body>Rᴇsᴇᴛ Iᴄᴏɴ</body>",
                    p -> saveIcon(p, view, home, authority, null));
        }
        if (results.page() > 0) button(view, 45, "previous", Material.ARROW, "<body>Previous items</body>",
                p -> iconPicker(p, home, query, results.page() - 1));
        if (results.page() + 1 < results.pages()) button(view, 53, "next", Material.ARROW, "<body>Next items</body>",
                p -> iconPicker(p, home, query, results.page() + 1));
        MenuPresentation.openItemMenu(messages, player, view.inventory);
        messages.sound(player, "menu-open", .35f, 1.1f);
    }

    private void iconGridAction(Player player, View grid, FencedPlayerWrite authority, Runnable action) {
        if (grid.pending || grid.reading || !grid.owner.equals(player.getUniqueId())
                || MenuPresentation.currentInventory(messages, player) != grid.inventory) return;
        if (!browser(player) || !HomeIcons.canChange(configs.file(MENU), player)) {
            messages.send(player, "error.no-permission");
            MenuPresentation.close(messages, player);
            return;
        }
        if (grid.revision != configs.revision()
                || !api.authority().currentWrite(player.getUniqueId()).filter(authority::equals).isPresent()) {
            changed(player);
            MenuPresentation.close(messages, player);
            return;
        }
        action.run();
    }

    private void saveIcon(Player player, View view, RegionalHomeStore.Home home, FencedPlayerWrite authority, Material selected) {
        if (selected != null && !HomeIcons.allowed(configs.file(MENU), selected)) { changed(player); return; }
        var edit = new RegionalHomeStore.Edit(UUID.randomUUID(), player.getUniqueId(), RegionalHomeStore.Action.ICON,
                home.name(), null, home.revision(), null, selected == null ? null : selected.name());
        apply(player, view, edit, authority, "browse");
    }
    void retire(UUID player){reads.remove(player);var epoch=epochs.remove(player);if(epoch!=null)epoch.incrementAndGet();}
    void close(){closed=true;reads.clear();epochs.values().forEach(AtomicLong::incrementAndGet);epochs.clear();}
    private void changed(Player p){tell(p,"changed","<red>Home, access or settings changed. Reopen /homes.</red>",Map.of());}
    private void tell(Player p,String key,String fallback,Map<String,?> values){messages.sendRaw(p,configs.file(MENU).getString("messages."+key,fallback),values);}
    private static Map<String,Object> location(RegionalSettings.Point p){return Map.of("world",p.worldId(),"x",p.x(),"y",p.y(),"z",p.z());}
    private View view(Player p,int size,String title,String fallback,Map<String,?> values,String command){
        return view(p,size,title,fallback,values,command,"homes-" + (title.equals("title") ? "browser" : title.replace("-title", "")));
    }
    private View view(Player p,int size,String title,String fallback,Map<String,?> values,String command,String id){
        var v=new View(p.getUniqueId(),configs.revision(),command);
        v.inventory=MenuPresentation.create(messages,v,size,messages.menuLegacy(configs.file(MENU).getString(title,fallback),values),id);
        return v;
    }
    private void icon(View v,int slot,String key,Material fallback,String name,List<String> lore,Map<String,?> values){v.inventory.setItem(slot,MenuItems.configured(configs.file(MENU),key,fallback,name,lore,messages,values));}
    private void button(View v,int slot,String key,Material fallback,String name,Consumer<Player> action){icon(v,slot,key,fallback,name,List.of(),Map.of());v.actions.put(slot,(p,right)->action.accept(p));}
    private void show(Player p,View v){
        var dialogActions = new HashSet<>(v.actions.keySet());
        dialogActions.removeAll(v.dialogHiddenSlots);
        MenuPresentation.open(messages, p, v.inventory, dialogActions, Map.of(), v.dialogFacts,
                (slot, click) -> activate(p, v, slot, click));
        messages.sound(p,"menu-open",.35f,1.1f);
    }
    @EventHandler(priority=EventPriority.HIGHEST) public void click(InventoryClickEvent event){
        if(!(event.getView().getTopInventory().getHolder() instanceof View view))return;
        boolean cancelled=event.isCancelled();event.setCancelled(true);
        if (!cancelled && event.getWhoClicked() instanceof Player p)
            activate(p, view, event.getRawSlot(), event.getClick());
    }
    private void activate(Player p, View view, int slot, ClickType click) {
        if(view.pending||view.reading||!view.owner.equals(p.getUniqueId())||view.revision!=configs.revision()
                ||(click!=ClickType.LEFT&&click!=ClickType.RIGHT)||!(view.command.equals("browse")?browser(p):allowed(p,view.command)))return;
        var action=view.actions.get(slot);if(action==null)return;view.pending=true;boolean right=click.isRightClick();
        scheduler.runEntity(p,()->{
            view.pending=false;
            if(!closed&&MenuPresentation.currentInventory(messages, p)==view.inventory&&view.revision==configs.revision()&&(view.command.equals("browse")?browser(p):allowed(p,view.command)))action.accept(p,right);
        },()->{});
    }
    @EventHandler(priority=EventPriority.HIGHEST) public void drag(InventoryDragEvent event){if(event.getView().getTopInventory().getHolder() instanceof View)event.setCancelled(true);}
    static final class View implements InventoryHolder {
        final UUID owner;final long revision;final String command;final Map<Integer,BiConsumer<Player,Boolean>> actions=new HashMap<>();Inventory inventory;boolean pending,reading;
        final Set<Integer> dialogHiddenSlots = new HashSet<>();
        List<Integer> dialogFacts;
        View(UUID owner,long revision,String command){this.owner=owner;this.revision=revision;this.command=command;}
        @Override public Inventory getInventory(){return inventory;}
    }
}
