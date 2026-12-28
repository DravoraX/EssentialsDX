// LOCAL DISPOSABLE ONLY: full inventory/custom metadata, disconnect, stale selection and rapid confirm.
// Not a simulation of physical power loss or every intermediate checkpoint.
const fs=require('node:fs'),path=require('node:path'),assert=require('node:assert/strict'),{DatabaseSync}=require('node:sqlite');
const platform=process.argv[2],ports={folia:25580,purpur:25584};if(!ports[platform])throw Error('Use folia|purpur fixtures');
const deps=process.env.EDX_CLIENT_DEPENDENCIES;if(!deps)throw Error('Set EDX_CLIENT_DEPENDENCIES');
const mc=require(path.join(deps,'minecraft-protocol')),nbt=require(path.join(deps,'prismarine-nbt')),data=require(path.join(deps,'minecraft-data'))('1.21.11');
const root=path.join('C:/Users/ZenBook/.codex/tmp/edx-native-20260915',platform),owner='350f43d8-fbab-30ea-bc53-56ce4e1a1338';
const directory=path.resolve(__dirname,'../../private/acceptance-20261009-gates/native');fs.mkdirSync(directory,{recursive:true});
const log=fs.createWriteStream(path.join(directory,`sale-inventory-edges-${platform}-${Date.now()}.jsonl`),{flags:'wx'});
const emit=(event,value)=>{const line=JSON.stringify({at:Date.now(),event,value},(_,v)=>typeof v==='bigint'?v.toString():v);console.log(line);log.write(line+'\n');};
const delay=ms=>new Promise(r=>setTimeout(r,ms));
const plain=x=>typeof x==='string'?x:Array.isArray(x)?x.map(plain).join(''):x&&typeof x==='object'?(x.text||x['']||x.translate||'')+plain(x.extra||[]):'';
const abc='abcdefghijklmnopqrstuvwxyz',caps='ᴀʙᴄᴅᴇꜰɢʜɪᴊᴋʟᴍɴᴏᴘǫʀsᴛᴜᴠᴡxʏᴢ';
const fold=x=>plain(x).toLowerCase().replace(/[ᴀʙᴄᴅᴇꜰғɢʜɪᴊᴋʟᴍɴᴏᴘǫʀᴛᴜᴠᴡʏᴢ]/g,c=>c==='ғ'?'f':abc[caps.indexOf(c)]);
const serialize=x=>JSON.stringify(x,(_,v)=>typeof v==='bigint'?v.toString():v);
const clients=[];let current,initialBalance,prepared=false;
function state(){const files=fs.readdirSync(path.join(root,'plugins/EssentialsDX/data')).filter(f=>f.includes('economy')&&f.endsWith('.sqlite'));assert.equal(files.length,1);const db=new DatabaseSync(path.join(root,'plugins/EssentialsDX/data',files[0]),{readOnly:true});try{return {
 balance:db.prepare('SELECT balance FROM edx_accounts WHERE id=?').get(owner).balance,
 credits:db.prepare("SELECT COUNT(*) n FROM edx_transactions WHERE target_id=? AND action='DEPOSIT'").get(owner).n,
 pending:db.prepare("SELECT COUNT(*) n FROM edx_sales WHERE player_id=? AND state NOT IN ('COMPLETE','CANCELLED')").get(owner).n
 };}finally{db.close();}}
function connect(){const c=mc.createClient({host:'127.0.0.1',port:ports[platform],username:'DXRegion2',auth:'offline',version:'1.21.11',clientSettings:{viewDistance:2}});
 const s={c,ready:false,ended:false,health:null,native:[],menu:[],window:null,seq:0,state:0,messages:[]};clients.push(s);
 c.on('update_health',p=>{s.health=p.health;if(p.health<=0){emit('FIXTURE_RESPAWN_REQUEST',platform);c.write('client_command',{payload:0});}});
 c.on('position',p=>{c.write('teleport_confirm',{teleportId:p.teleportId});if(!s.ready)c.write('player_loaded',{});s.ready=true;});c.on('chunk_batch_finished',()=>c.write('chunk_batch_received',{chunksPerTick:8}));
 c.on('open_window',p=>{s.window=p.windowId;s.seq++;s.menu=[];});
 c.on('window_items',p=>{if(p.windowId===0)s.native=p.items;if(p.windowId===s.window){s.menu=p.items;s.state=p.stateId;}});
 c.on('set_slot',p=>{if(p.windowId===0)s.native[p.slot]=p.item;if(p.windowId===s.window){s.menu[p.slot]=p.item;s.state=p.stateId;}});
 c.on('set_player_inventory',p=>{if(p.slotId>=0&&p.slotId<36)s.native[p.slotId<9?p.slotId+36:p.slotId]=p.contents;});
 c.on('close_window',()=>{s.window=null;});
 c.on('system_chat',p=>{let raw;try{raw=nbt.simplify(p.content);}catch{raw=p.content;}const text=fold(raw);s.messages.push(text);emit('CHAT',text);});
 c.on('error',e=>emit('CLIENT_ERROR',e.message));c.on('end',reason=>{s.ended=true;emit('END',reason);});return s;
}
function storage(s){return Array.from({length:36},(_,slot)=>{const item=s.window!==null?s.menu[slot<9?81+slot:54+slot-9]:s.native[slot<9?36+slot:slot];return item?.itemCount?item:null;});}
const count=(s,name)=>storage(s).reduce((n,i)=>n+(i?.itemId===data.itemsByName[name].id?i.itemCount:0),0);
async function wait(predicate,label){const started=Date.now();while(!predicate()){if(Date.now()-started>30000)throw Error('Timeout: '+label);await delay(30);}}
async function login(){const s=connect();current=s;await wait(()=>s.ready&&!s.ended&&s.health>0,'living fixture login');await delay(2000);if(s.window!==null)throw Error('Fixture has an unexpected welcome menu');return s;}
async function command(s,text,predicate){const from=s.messages.length;emit('COMMAND',text);s.c.chat(text);await wait(()=>s.messages.slice(from).some(predicate),text);await delay(200);}
async function open(s){const before=s.seq;s.c.chat('/sell');await wait(()=>s.seq>before&&s.menu.length>=90,'sell menu');}
function click(s,slot,mode=0,button=0){s.c.write('window_click',{windowId:s.window,stateId:s.state,slot,mouseButton:button,mode,changedSlots:[],cursorItem:null});}
async function close(s){s.c.write('close_window',{windowId:s.window});s.window=null;await delay(500);}
(async()=>{
 let s=await login();const before=state();initialBalance=before.balance;assert.equal(before.pending,0);assert(storage(s).every(i=>!i),'Test inventory must start empty; never delete unrelated items');prepared=true;
 s.c.write('held_item_slot',{slotId:0});await command(s,'/item diamond 4',t=>t.includes('4')&&t.includes('diamond'));
 await command(s,'/itemname EDX_Unpriced_Fixture',t=>t.includes('name')||t.includes('renamed'));
 await command(s,'/lore add FixtureOnly_Unpriced',t=>t.includes('lore'));
 await command(s,'/item diamond 4',t=>t.includes('4')&&t.includes('diamond'));
 await command(s,'/item barrier 2176',t=>t.includes('2176')&&t.includes('barrier'));
 await wait(()=>storage(s).filter(Boolean).length===36,'36 full native storage slots');
 const original=serialize(storage(s)),custom=serialize(storage(s)[0]);assert.equal(count(s,'diamond'),8);assert.equal(count(s,'barrier'),2176);
 await open(s);for(const [mode,button] of [[2,8],[6,0]]){click(s,82,mode,button);await delay(200);assert.equal(serialize(storage(s)),original,'Shortcut did not move items');}
 click(s,81);await delay(300);assert(!s.menu[0]?.itemCount,'Custom named/lore item was not offered for sale');
 click(s,82,1);await delay(300);assert.equal(s.menu[0]?.itemCount,4,'Shift-click selected the priced stack');assert.equal(serialize(storage(s)),original);
 s.c.end('disconnect with selected full inventory');await wait(()=>s.ended,'disconnect');await delay(900);s=await login();
 assert.equal(serialize(storage(s)),original,'Full inventory and metadata retained after disconnect');assert.deepEqual(state(),before);
 await open(s);click(s,82);await delay(200);s.c.write('held_item_slot',{slotId:1});
 await command(s,'/more 3',t=>t.includes('3'));const staleFrom=s.messages.length;click(s,53);
 await wait(()=>s.messages.slice(staleFrom).some(t=>t.includes('changed')||t.includes('failed')),'stale selection rejection');assert.deepEqual(state(),before);
 await wait(()=>s.window===null,'stale selection chest closed');await command(s,'/more 4',t=>t.includes('4'));assert.equal(serialize(storage(s)),original);
 await open(s);click(s,82);await delay(200);const saleFrom=s.messages.length;click(s,53);click(s,53);
 await wait(()=>s.messages.slice(saleFrom).some(t=>t.includes('sold')&&t.includes('400.00')),'exact single selected sale');
 await wait(()=>Number(state().balance)===Number(before.balance)+400,'single SQL credit');await delay(1200);
 assert.equal(state().credits,before.credits+1);assert.equal(state().pending,0);assert.equal(count(s,'diamond'),4);assert.equal(count(s,'barrier'),2176);assert.equal(serialize(storage(s)[0]),custom,'Custom item metadata preserved');
 await command(s,'/sellall',t=>t.includes('not holding')||t.includes('sellable'));assert.equal(count(s,'diamond'),4);assert.equal(count(s,'barrier'),2176);
 emit('PASS',{platform,checks:['36-full-slots','named-and-lore-item-protection','shortcut-no-transfer','shift-click-selects','disconnect-selected-menu-preserves-items-and-metadata','stale-selection-no-credit','rapid-confirm-one-credit','custom-and-unpriced-unsold'],saleCredit:400});
})().catch(e=>{emit('FAIL',{message:e.message,stack:e.stack});process.exitCode=1;}).finally(async()=>{
 if(prepared&&current&&!current.ended){try{if(current.window!==null){
  if(current.menu[0]?.itemCount){click(current,0);await delay(250);}
  await close(current);
 }
  await command(current,'/clearinventory DXRegion2',t=>t.includes('confirm'));await command(current,'/clearinventory DXRegion2 confirm',t=>t.includes('inventory cleared'));
  const difference=Number(state().balance)-Number(initialBalance);if(difference>0)await command(current,'/eco take DXRegion2 '+difference,t=>t.includes('completed'));
  assert.equal(state().balance,initialBalance);emit('RESTORED',{balance:initialBalance,inventory:'empty disposable inventory'});
 }catch(e){emit('CLEANUP_FAILURE',e.message);process.exitCode=1;}}
 clients.forEach(s=>{if(!s.ended)s.c.end('sale edge acceptance complete');});await delay(300);log.end();
});
