// Loopback-only, destructive-to-TEST-PLAYER inventory acceptance. Never run against production.
// Prerequisite: named test player is OP; default test fixture uses DXAudit.
const path = require('node:path');
const fs = require('node:fs');
const assert = require('node:assert/strict');
const dependencies = process.env.EDX_CLIENT_DEPENDENCIES || path.resolve(__dirname, '../../.runtime-tests/client/node_modules');
const mc = require(path.join(dependencies, 'minecraft-protocol'));
const nbt = require(path.join(dependencies, 'prismarine-nbt'));
const data = require(path.join(dependencies, 'minecraft-data'))('1.21.11');
const port = Number(process.argv[2] || 25579);
if (![25579,25580,25583,25584].includes(port)) throw Error('Use an isolated EssentialsDX runtime fixture port.');
const logPath = path.join(__dirname, `kits-${port}-${Date.now()}.jsonl`);
const log = fs.createWriteStream(logPath);
const client = mc.createClient({host:'127.0.0.1',port,username:process.argv[3] || 'DXAudit',auth:'offline',version:'1.21.11',clientSettings:{viewDistance:2}});
let ready = false, window = null, state = 0, contents = [], windowSequence = 0, ended = false;
let messages = [], inventory = [];
const delay = ms => new Promise(resolve => setTimeout(resolve,ms));
const emit = (event,payload) => { const line=JSON.stringify({time:Date.now(),event,payload},(_,v)=>typeof v==='bigint'?v.toString():v); log.write(line+'\n'); if(['COMMAND','PASS','FAIL','ERROR','KICK','END','METADATA'].includes(event))console.log(line); };
const clean = x => { try { return nbt.simplify(x); } catch { return x; } };
const wait = async (predicate,label) => { const start=Date.now(); while (!predicate()) { if(ended || Date.now()-start>12000) throw Error('Timeout: '+label); await delay(40); } };
client.on('position',p=>{client.write('teleport_confirm',{teleportId:p.teleportId}); if(!ready){client.write('player_loaded',{});ready=true;}});
client.on('chunk_batch_finished',()=>client.write('chunk_batch_received',{chunksPerTick:8}));
client.on('system_chat',p=>{ const value=clean(p.content);messages.push(value);emit('MESSAGE',value); });
client.on('open_window',p=>{window=p.windowId;windowSequence++;contents=[];emit('OPEN',clean(p.windowTitle));});
client.on('window_items',p=>{if(p.windowId===0) inventory=p.items;if(p.windowId===window){contents=p.items;state=p.stateId;emit('CONTENTS',p.items.flatMap((i,s)=>i.itemCount?[{slot:s,item:data.items[i.itemId]?.name,count:i.itemCount}]:[]));}});
client.on('set_slot',p=>{if(p.windowId===0)inventory[p.slot]=p.item;if(p.windowId===window){state=p.stateId;contents[p.slot]=p.item;}});
client.on('set_player_inventory',p=>{inventory[p.slotId]=p.contents;});
client.on('error',e=>emit('ERROR',e.message));
client.on('kick_disconnect',p=>emit('KICK',p));
client.on('end',r=>{ended=true;emit('END',r);});
const command=async text=>{emit('COMMAND',text);client.chat(text);await delay(600);};
const close=async()=>{if(window!==null)client.write('close_window',{windowId:window});window=null;await delay(200);};
const openCommand=async text=>{const before=windowSequence;await command(text);await wait(()=>windowSequence>before&&contents.length>=54,text);};
const click=async (slot,right=false)=>{assert.notEqual(window,null);client.write('window_click',{windowId:window,stateId:state,slot,mouseButton:right?1:0,mode:0,changedSlots:[],cursorItem:null});await delay(450);};
const isItem=(slot,name)=>contents[slot]?.itemCount>0&&data.items[contents[slot].itemId]?.name===name;
// Creative inventory packets are native owner-player operations on both Paper
// and Folia. Folia intentionally omits the vanilla /minecraft:item command.
const creativeSlot=async(slot,name,count=1)=>{client.write('set_creative_slot',{slot,item:{itemCount:count,itemId:data.itemsByName[name].id,addedComponentCount:0,removedComponentCount:0,components:[],removeComponents:[]}});await delay(200);};
const body=x=>JSON.stringify(x);
(async()=>{
  await wait(()=>ready&&client.chat,'login');await delay(1500);
  // First-join work can delay command processing beyond the fixed command pause.
  // Force a transition and wait for the server acknowledgement before sending
  // creative inventory packets (otherwise survival mode silently rejects them).
  await command('/minecraft:gamemode survival');
  const beforeCreative=messages.length;
  await command('/minecraft:gamemode creative');
  await wait(()=>messages.slice(beforeCreative).some(value=>body(value).includes('commands.gamemode.success.self')&&body(value).includes('gameMode.creative')),'creative mode acknowledgement');
  await close();
  await command('/minecraft:clear @s');
  await command('/minecraft:give @s minecraft:diamond_sword[minecraft:custom_name={text:"DX Metadata"},minecraft:enchantments={"minecraft:sharpness":3},minecraft:custom_model_data={floats:[37.0]},minecraft:custom_data={edx_probe:1}] 1');
  await creativeSlot(8,'diamond_boots');
  await creativeSlot(45,'shield');
  await openCommand('/kit save dx_acceptance'); await click(51); await delay(1000);
  await openCommand('/kit edit dx_acceptance');
  assert(isItem(0,'diamond_sword'),'copied sword'); assert(isItem(36,'diamond_boots'),'copied armor'); assert(isItem(40,'shield'),'copied offhand');
  const metadata=body(contents[0]); assert(metadata.includes('DX Metadata'),'custom name captured'); emit('METADATA',contents[0]);
  // Set cooldown to zero through the studio; new test kit defaults to 24h.
  await click(48); for(let i=0;i<24;i++)await click(15,true); await click(49); await click(53); await click(51); await delay(1000);
  await close(); await command('/minecraft:clear @s');
  await openCommand('/kit dx_acceptance'); await click(51); await delay(1800);
  await openCommand('/kit edit dx_acceptance');
  const definition=body(contents[0]); assert.equal(definition,metadata,'definition unchanged by claim'); await close();
  await openCommand('/kit save dx_received'); await click(51); await delay(1000);
  await openCommand('/kit edit dx_received');
  assert(isItem(0,'diamond_sword'),'received sword');assert(isItem(36,'diamond_boots'),'auto-equipped boots');assert(isItem(40,'shield'),'auto-equipped offhand');
  assert.equal(body(contents[0]),metadata,'metadata round trip'); await close();
  // Occupy every slot, including equipment; grant must remain private and not overwrite.
  for(let s=0;s<36;s++)await creativeSlot(s<9?36+s:s,'cobblestone',64);
  await creativeSlot(8,'iron_boots');
  await creativeSlot(45,'totem_of_undying');
  await openCommand('/kit dx_acceptance'); await click(51);await delay(1500);
  await command('/kit claim');await delay(500);
  await command('/minecraft:clear @s');await command('/kit claim');await delay(1400);
  await openCommand('/kit save dx_overflow_received');await click(51);await delay(1000);
  await openCommand('/kit edit dx_overflow_received');
  assert(isItem(0,'diamond_sword'),'overflow sword recovered');assert(isItem(36,'diamond_boots'),'overflow armor recovered');assert(isItem(40,'shield'),'overflow offhand recovered');
  assert.equal(body(contents[0]),metadata,'overflow metadata round trip');await close();
  // The bundled starter tier 2 costs ten XP levels, not money. A confirmed upgrade
  // must change the exact preview while retaining the already received inventory.
  await command('/minecraft:experience set @s 15 levels');
  await openCommand('/kit upgrade starter');await click(51);await delay(1000);
  await openCommand('/kit preview starter');assert(isItem(0,'iron_sword'),'tier upgrade preview');await close();
  emit('PASS',{checks:['capture-inventory-armor-offhand','editor-cooldown','claim-confirmation','auto-equip','exact-metadata','full-inventory-overflow','overflow-recovery','xp-tier-upgrade-preview'],logPath});
  client.end('kit acceptance complete');log.end();
})().catch(async e=>{emit('FAIL',{message:e.message,stack:e.stack});client.end('acceptance failed');log.end();process.exitCode=1;});
