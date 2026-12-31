'use strict';
// Only run on a disposable loopback Paper 1.21.11 fixture. Give DXWorthPaper op,
// leave DXTradeGuest unprivileged, and install the default EssentialsDX configs.
const assert = require('node:assert/strict');
const path = require('node:path');
const deps = process.env.EDX_CLIENT_DEPENDENCIES;
const mc = require(path.join(deps, 'minecraft-protocol'));
const nbt = require(path.join(deps, 'prismarine-nbt'));
const data = require(path.join(deps, 'minecraft-data'))('1.21.11');
const sleep = ms => new Promise(r => setTimeout(r, ms));
const item = (s, name, n) => s?.itemId === data.itemsByName[name].id && s.itemCount === n;
const clients = [];
function connect(username) {
    const c = mc.createClient({host:'127.0.0.1',port:Number(process.argv[2]),username,auth:'offline',version:'1.21.11'});
    const state = {c, username, native:[], menu:[], chat:[], id:null, seq:0};
    clients.push(state);
    c.on('position',p => {
        c.write('teleport_confirm',{teleportId:p.teleportId});
        if (!state.ready) c.write('player_loaded',{});
        state.ready = true;
    });
    c.on('chunk_batch_finished',() => c.write('chunk_batch_received',{chunksPerTick:8}));
    c.on('open_window',p => { state.id = p.windowId; state.seq++; state.menu = []; state.title = nbt.simplify(p.windowTitle); });
    c.on('close_window',() => { state.id=null; });
    c.on('window_items',p => {
        if (p.windowId === 0) state.native=p.items;
        if (p.windowId === state.id) {state.menu=p.items; state.rev=p.stateId;}
    });
    c.on('set_slot',p => {
        if (p.windowId === 0) state.native[p.slot]=p.item;
        if (p.windowId === state.id) {state.menu[p.slot]=p.item; state.rev=p.stateId;}
    });
    c.on('set_player_inventory',p => {
        if (p.slotId >= 0 && p.slotId < 36) state.native[p.slotId < 9 ? p.slotId + 36 : p.slotId] = p.contents;
    });
    c.on('system_chat',p => state.chat.push(nbt.simplify(p.content)));
    c.on('kick_disconnect',p => console.error('Kick',nbt.simplify(p.reason)));
    c.on('error',e => console.error(e.stack));
    state.cmd = async text => { c.chat('/' + text); await sleep(260); };
    state.close = async () => {if (state.id != null) {c.write('close_window',{windowId:state.id}); state.id=null;} await sleep(300);};
    state.click = async (slot,button=0,mode=0) => {
        assert.notEqual(state.id,null,'menu missing');
        c.write('window_click',{windowId:state.id,stateId:state.rev,slot,mouseButton:button,mode,changedSlots:[],cursorItem:null});
        await sleep(260);
    };
    return state;
}
async function wait(check, what, timeout=8000) {
    const until=Date.now()+timeout;
    while(!check()) {
        if (Date.now()>until) throw new Error('Timed out waiting for ' + what);
        await sleep(70);
    }
}
const brief = slots => slots.map((s,i) => s?.itemCount ? [i,data.items[s.itemId]?.name,s.itemCount] : null).filter(Boolean);
(async () => {
    const a = connect('DXWorthPaper'), b = connect('DXTradeGuest');
    await wait(()=>a.ready && b.ready, 'logins',30000);
    await sleep(3850);
    await a.close(); await b.close();
    for (const cmd of ['minecraft:tp DXTradeGuest DXWorthPaper','minecraft:clear DXWorthPaper','minecraft:clear DXTradeGuest',
        'minecraft:item replace entity DXWorthPaper hotbar.0 with minecraft:diamond 5',
        'minecraft:item replace entity DXTradeGuest hotbar.0 with minecraft:emerald 3']) await a.cmd(cmd);
    await wait(()=>item(a.native[36],'diamond',5) && item(b.native[36],'emerald',3),'starting stacks');
    await b.cmd('invrestore DXWorthPaper');
    await b.cmd('ecrestore DXWorthPaper');
    assert.equal(b.id,null);
    console.log('PASS non-op cannot open either restore command');
    await a.cmd('trade');
    await wait(()=>a.id && a.menu.length===90,'picker');
    await a.click(9);
    await b.cmd('trade accept DXWorthPaper');
    await wait(()=>a.id && b.id && a.menu.length===90 && b.menu.length===90,'both trade menus');
    await a.click(81,1);
    await wait(()=>item(b.menu[14],'diamond',1),'mirror');
    await b.click(14,0,1);
    assert(item(b.menu[14],'diamond',1));
    await b.click(81);
    await a.click(46); await b.click(46);
    await wait(()=>item(a.menu[49],'clock',1),'countdown');
    await a.click(81,1);
    await wait(()=>item(a.menu[46],'yellow_concrete',1) && item(b.menu[46],'yellow_concrete',1),'both approvals reset');
    await a.click(46); await b.click(46);
    await wait(()=>!a.id && !b.id,'countdown settlement',10500);
    await wait(()=>item(a.native[36],'diamond',3) && item(a.native[37],'emerald',3) && item(b.native[36],'diamond',2),'partial swap');
    console.log('PASS player picker, mirrored partial offers, read-only counterpart, reset and exact settlement');
    await a.cmd('minecraft:item replace entity DXWorthPaper hotbar.2 with minecraft:shulker_box[minecraft:container=[{slot:0,item:{id:"minecraft:nether_star",count:2}}]]');
    await a.cmd('trade DXTradeGuest'); await b.cmd('trade accept');
    await wait(()=>a.id && b.id,'cancel deal');
    await a.click(83); await wait(()=>item(b.menu[14],'shulker_box',1),'box in offer');
    await b.click(14,1,1);
    await wait(()=>item(b.menu[9],'nether_star',2),'read-only shulker contents');
    await b.click(9,0,1); assert(item(b.menu[9],'nether_star',2));
    await b.click(49);
    await wait(()=>item(b.menu[14],'shulker_box',1),'return from inspection');
    await b.click(81); await a.close();
    await wait(()=>!b.id,'partner menu closed');
    assert(item(b.native[36],'diamond',2));
    assert(item(a.native[38],'shulker_box',1));
    console.log('PASS shulker inspection, read-only contents and close cancellation preserve items');
    await a.cmd('minecraft:item replace entity DXTradeGuest enderchest.0 with minecraft:gold_block 7');
    await a.cmd('minecraft:item replace entity DXTradeGuest armor.head with minecraft:diamond_helmet');
    await a.cmd('minecraft:item replace entity DXTradeGuest weapon.offhand with minecraft:totem_of_undying');
    await a.cmd('invrestore DXTradeGuest save');
    await sleep(600);
    await a.cmd('minecraft:clear DXTradeGuest');
    await a.cmd('minecraft:item replace entity DXTradeGuest enderchest.0 with minecraft:iron_block 9');
    await a.cmd('inventoryrestore DXTradeGuest');
    await wait(()=>a.id && item(a.menu[9],'writable_book',1),'manual history');
    await a.click(9);
    await wait(()=>item(a.menu[36],'diamond',2) && item(a.menu[0],'diamond_helmet',1) && item(a.menu[5],'totem_of_undying',1),'loadout preview');
    await a.click(36,0,1);
    assert(item(a.menu[36],'diamond',2));
    await a.click(51);
    await wait(()=>item(a.menu[9],'gold_block',7),'ender preview');
    await a.click(49); await wait(()=>item(a.menu[15],'lime_concrete',1),'review');
    await a.click(11);
    await wait(()=>item(a.menu[9],'gold_block',7),'back to preview');
    await a.click(49); await a.click(15); await wait(()=>!a.id,'ender restore');
    assert(!b.native[36]?.itemCount,'ender restore must not change inventory');
    await a.cmd('enderchest DXTradeGuest');
    await wait(()=>item(a.menu[0],'gold_block',7),'live ender contents');
    await a.close();
    console.log('PASS inventory, armor and offhand preview, isolated ender chest restore and confirmation back button');
    await a.cmd('invrestore DXTradeGuest');
    await wait(()=>item(a.menu[9],'totem_of_undying',1),'safety snapshot');
    await a.click(10); await a.click(49);
    await a.cmd('minecraft:item replace entity DXTradeGuest hotbar.0 with minecraft:stone 6');
    await a.click(15);
    assert(item(b.native[36],'stone',6),'stale review overwrote changed inventory');
    await a.close();
    await a.cmd('invrestore DXTradeGuest'); await a.click(10); await a.click(49); await a.click(15);
    await wait(()=>!a.id && item(b.native[36],'diamond',2) && item(b.native[5],'diamond_helmet',1)
        && item(b.native[45],'totem_of_undying',1),'inventory armor and offhand restored');
    await a.cmd('enderchest DXTradeGuest'); await wait(()=>item(a.menu[0],'gold_block',7),'inventory left ender chest alone'); await a.close();
    await a.cmd('invrestore DXTradeGuest'); await a.click(9); await a.click(49); await a.click(15);
    await wait(()=>!a.id && item(b.native[36],'stone',6) && !b.native[5]?.itemCount && !b.native[45]?.itemCount,'undo using safety snapshot');
    console.log('PASS stale review refused, isolated inventory restore and undo from persisted backup');
    await a.cmd('minecraft:give DXTradeGuest cobblestone 2240');
    await a.cmd('trade DXTradeGuest'); await b.cmd('trade accept');
    await wait(()=>a.id && b.id,'full inventory deal');
    await a.click(81); await a.click(46); await b.click(46);
    await wait(()=>!a.id && !b.id,'full inventory cancellation',11000);
    assert(item(a.native[36],'diamond',3));
    assert(item(b.native[36],'stone',6));
    await a.cmd('minecraft:clear DXTradeGuest cobblestone');
    console.log('PASS full inventory rejects a one-way transfer without losing the offered items');
    await sleep(800);
    await a.cmd('trade DXTradeGuest'); await b.cmd('trade accept');
    await wait(()=>a.id && b.id,'disconnect deal');
    await a.click(81); await b.click(81); await a.click(46); await b.click(46);
    b.c.end('test disconnect');
    await wait(()=>!a.id,'disconnect cancels countdown');
    assert(item(a.native[36],'diamond',3));
    await a.cmd('ecrestore DXTradeGuest');
    await wait(()=>a.id && a.menu.length===90,'offline timeline');
    await a.click(9); await wait(()=>item(a.menu[9],'gold_block',7),'offline ender preview');
    await a.click(49);
    assert.equal(a.menu.length,90);
    console.log('PASS disconnect during countdown, offline history and blocked offline mutation');
    await a.close();
    await a.cmd('minecraft:kill DXWorthPaper');
    await sleep(450);
    a.c.write('client_command',{actionId:0}); await sleep(1750);
    await a.cmd('invrestore DXWorthPaper');
    await wait(()=>a.id && item(a.menu[9],'skeleton_skull',1),'death entry');
    await a.click(9);
    await wait(()=>item(a.menu[36],'diamond',3) && item(a.menu[38],'shulker_box',1),'pre-death inventory');
    console.log('PASS pre-death snapshot preserves the original hotbar');
})().catch(e => {
    console.error(e.stack);
    for (const s of clients) console.error(s.username, s.title, s.id, brief(s.menu), brief(s.native), JSON.stringify(s.chat.slice(-5)).slice(-2100));
    process.exitCode=1;
}).finally(()=>{
    clients.forEach(s=>s.c.end('test complete'));
    setTimeout(()=>process.exit(process.exitCode ?? 0),800).unref();
});
