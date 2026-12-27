// Fixed loopback Paper/Folia fixtures ONLY. Native full-inventory receipt boundary,
// not every crash instant or physical power loss. Separate test addon; never ship it.
const fs=require('node:fs'),path=require('node:path'),assert=require('node:assert/strict'),crypto=require('node:crypto');
const {DatabaseSync}=require('node:sqlite');const [stage,platform,run]=process.argv.slice(2),ports={paper:25579,folia:25580};
if(!ports[platform]||!['arm','verify'].includes(stage)||!/^[a-z0-9-]{1,24}$/.test(run||''))throw Error('Use arm|verify paper|folia unique-run');
const deps=process.env.EDX_CLIENT_DEPENDENCIES;if(!deps)throw Error('Set EDX_CLIENT_DEPENDENCIES');
const mc=require(path.join(deps,'minecraft-protocol')),nbt=require(path.join(deps,'prismarine-nbt')),data=require(path.join(deps,'minecraft-data'))('1.21.11');
const root=path.join('C:/Users/ZenBook/.codex/tmp/edx-native-20260915',platform),owner='350f43d8-fbab-30ea-bc53-56ce4e1a1338';
const folder=path.resolve(__dirname,'../../private/acceptance-20261015-recovery/native');fs.mkdirSync(folder,{recursive:true});
const manifestPath=path.join(folder,`${platform}-full-${run}-manifest.json`);if(stage==='arm'&&fs.existsSync(manifestPath))throw Error('Prior evidence must be preserved');
const log=fs.createWriteStream(path.join(folder,`${platform}-full-${stage}-${Date.now()}.jsonl`),{flags:'wx'});
const json=x=>JSON.stringify(x,(_,v)=>typeof v==='bigint'?v.toString():v);
const canonical=x=>typeof x==='bigint'?x.toString():Array.isArray(x)?x.map(canonical):x&&typeof x==='object'?Object.fromEntries(Object.keys(x).sort().map(k=>[k,canonical(x[k])])):x;
const hash=x=>crypto.createHash('sha256').update(json(canonical(x))).digest('hex');
const emit=(event,value)=>{const line=json({at:Date.now(),event,value});log.write(line+'\n');console.log(line);};
const abc='abcdefghijklmnopqrstuvwxyz',caps='ᴀʙᴄᴅᴇꜰɢʜɪᴊᴋʟᴍɴᴏᴘǫʀsᴛᴜᴠᴡxʏᴢ';
const plain=x=>typeof x==='string'?x:Array.isArray(x)?x.map(plain).join(''):x&&typeof x==='object'?(x.text||x['']||x.translate||'')+plain(x.extra||[]):'';
const fold=x=>plain(x).toLowerCase().replace(/[ᴀʙᴄᴅᴇꜰғɢʜɪᴊᴋʟᴍɴᴏᴘǫʀᴛᴜᴠᴡʏᴢ]/g,c=>c==='ғ'?'f':abc[caps.indexOf(c)]);
const clients=[],delay=ms=>new Promise(r=>setTimeout(r,ms));let prepared=false,finishedArm=false,current;
function state(){const name=platform==='paper'?'economy.yml.sqlite':'economy.sqlite';const db=new DatabaseSync(path.join(root,'plugins/EssentialsDX/data',name),{readOnly:true});try{return {
 balance:db.prepare('SELECT balance FROM edx_accounts WHERE id=?').get(owner).balance,
 sales:db.prepare('SELECT id,state,amount FROM edx_sales WHERE player_id=? ORDER BY created_at,id').all(owner),
 credits:db.prepare("SELECT id FROM edx_transactions WHERE target_id=? AND action='DEPOSIT'").all(owner)
 };}finally{db.close();}}
async function native(){return nbt.simplify((await nbt.parse(fs.readFileSync(path.join(root,'world/playerdata',owner+'.dat')))).parsed);}
function connect(){const c=mc.createClient({host:'127.0.0.1',port:ports[platform],username:'DXRegion2',auth:'offline',version:'1.21.11',clientSettings:{viewDistance:2}});
 const s={c,ready:false,health:null,loading:true,ended:false,messages:[],items:[],menu:[],window:null,sequence:0,state:0};clients.push(s);current=s;
 c.on('respawn',()=>s.loading=true);c.on('position',p=>{c.write('teleport_confirm',{teleportId:p.teleportId});if(s.loading){c.write('player_loaded',{});s.loading=false;}s.ready=true;});
 c.on('update_health',p=>{s.health=p.health;if(p.health<=0)c.write('client_command',{payload:0});});
 c.on('chunk_batch_finished',()=>c.write('chunk_batch_received',{chunksPerTick:8}));
 c.on('open_window',p=>{s.window=p.windowId;s.sequence++;s.menu=[];});c.on('close_window',()=>s.window=null);
 c.on('window_items',p=>{if(p.windowId===0)s.items=p.items;if(p.windowId===s.window){s.menu=p.items;s.state=p.stateId;}});
 c.on('set_slot',p=>{if(p.windowId===0)s.items[p.slot]=p.item;if(p.windowId===s.window){s.menu[p.slot]=p.item;s.state=p.stateId;}});
 c.on('set_player_inventory',p=>{if(p.slotId>=0&&p.slotId<36)s.items[p.slotId<9?p.slotId+36:p.slotId]=p.contents;});
 c.on('system_chat',p=>{const text=fold(nbt.simplify(p.content));s.messages.push(text);emit('CHAT',text);});
 c.on('end',reason=>{s.ended=true;emit('END',reason);});c.on('error',e=>emit('CLIENT_ERROR',e.message));return s;
}
async function wait(predicate,label,timeout=30000){const start=Date.now();while(!await predicate()){if(Date.now()-start>timeout)throw Error('Timeout: '+label);await delay(25);}}
async function login(){const s=connect();await wait(()=>s.ready&&s.health>0&&!s.ended,'living fixture login');await delay(1500);return s;}
async function command(s,text,predicate){const from=s.messages.length;emit('COMMAND',text);s.c.chat(text);await wait(()=>s.messages.slice(from).some(predicate),text);await delay(200);}
function storage(s){return Array.from({length:36},(_,slot)=>s.window!==null?s.menu[slot<9?81+slot:54+slot-9]:s.items[slot<9?36+slot:slot]).map(i=>i?.itemCount?i:null);}
const count=(s,name)=>storage(s).reduce((n,i)=>n+(i?.itemId===data.itemsByName[name].id?i.itemCount:0),0);
function click(s,slot){s.c.write('window_click',{windowId:s.window,stateId:s.state,slot,mouseButton:0,mode:0,changedSlots:[],cursorItem:null});}
async function close(s){if(s.window!==null){s.c.write('close_window',{windowId:s.window});s.window=null;await delay(200);}}
const receipt=p=>p.BukkitValues?.['essentialsdx:sale_inventory_checkpoint_v1'];
(async()=>{
 let s=await login();if(stage==='arm')assert.equal(Number(state().balance),1000);
 if(stage==='verify'){
  const saved=JSON.parse(fs.readFileSync(manifestPath,'utf8'));
  const artifact=crypto.createHash('sha256').update(fs.readFileSync(path.join(root,'plugins/EssentialsDX-0.2.11.jar'))).digest('hex');assert.equal(artifact,saved.artifactSha256);
  await wait(()=>state().sales.find(row=>row.id===saved.id)?.state==='COMPLETE'&&Number(state().balance)===1400,'receipt recovery');
  assert.equal(state().credits.filter(row=>row.id===saved.id).length,1);assert.equal(count(s,'diamond'),4);assert.equal(count(s,'barrier'),2176);
  let player=await native();assert.equal(receipt(player),saved.id);assert.equal(hash(player.Inventory),saved.nativeInventorySha256,'Custom/native inventory metadata retained');
  s.c.end('first recovery login complete');await wait(()=>s.ended,'logout');await delay(900);s=await login();
  assert.equal(Number(state().balance),1400);assert.equal(state().credits.filter(row=>row.id===saved.id).length,1);
  player=await native();assert.equal(hash(player.Inventory),saved.nativeInventorySha256,'Second login never repeats debit or restores sold items');
  prepared=true;await close(s);await command(s,'/clearinventory DXRegion2',t=>t.includes('confirm'));
  await command(s,'/clearinventory DXRegion2 confirm',t=>t.includes('inventory cleared'));
  await command(s,'/eco take DXRegion2 400',t=>t.includes('completed')&&t.includes('1000.00'));prepared=false;
  emit('PASS',{platform,id:saved.id,checks:['full-inventory-native-receipt-process-crash','custom-name-and-lore-preserved','single-400-credit','second-login-no-replay','same-artifact-hash','inventory-and-balance-restored']});return;
 }
 assert(storage(s).every(i=>!i),'Refuse to delete unrelated inventory');assert(state().sales.every(row=>['COMPLETE','CANCELLED'].includes(row.state)));prepared=true;
 s.c.write('held_item_slot',{slotId:0});await delay(150);
 await command(s,'/item diamond 4',t=>t.includes('4')&&t.includes('diamond'));
 await command(s,'/itemname EDX_Crash_Unpriced',t=>t.includes('name'));
 await command(s,'/lore add Native_Crash_Metadata',t=>t.includes('lore'));
 await command(s,'/item diamond 4',t=>t.includes('4')&&t.includes('diamond'));
 await command(s,'/item barrier 2176',t=>t.includes('2176')&&t.includes('barrier'));
 await wait(()=>storage(s).filter(Boolean).length===36,'all storage slots full');assert.equal(count(s,'diamond'),8);assert.equal(count(s,'barrier'),2176);
 // Persist a known pre-sale native snapshot independently of the later interrupted sale.
 s.c.end('persist full native inventory baseline');await wait(()=>s.ended,'baseline logout');await delay(900);s=await login();
 const baseline=await native();assert.equal(baseline.Inventory.length,36);
 const retained=baseline.Inventory.filter(i=>i.Slot!==1);assert.equal(retained.length,35);
 const previous=state().sales.map(row=>row.id),sequence=s.sequence;s.c.chat('/sell');await wait(()=>s.sequence>sequence&&s.menu.length>=90,'sell menu');
 click(s,82);await delay(300);assert.equal(s.menu[10]?.itemCount,4);
 await command(s,'/edxsalegate arm',t=>t.includes('gate armed'));click(s,48);
 let found,player;await wait(async()=>{player=await native();const current=state(),id=receipt(player);found=current.sales.find(row=>row.id===id&&!previous.includes(id));return found?.state==='DEBIT_INTENT'&&Number(current.balance)===1000&&hash(player.Inventory)===hash(retained);},'35 retained stacks plus receipt before SQL credit',4000);
 const manifest={platform,id:found.id,state:found.state,amount:found.amount,balanceBeforeCredit:1000,inventoryCheckpointValidated:true,nativeInventoryCount:35,nativeInventorySha256:hash(player.Inventory),
  artifactSha256:crypto.createHash('sha256').update(fs.readFileSync(path.join(root,'plugins/EssentialsDX-0.2.11.jar'))).digest('hex')};
 fs.writeFileSync(manifestPath,json(manifest),{flag:'wx'});finishedArm=true;emit('CRASH_READY',manifest);
 await wait(()=>s.ended,'verified fixture-process force-stop',120000);emit('PASS',{platform,stage,id:found.id});
})().catch(e=>{emit('FAIL',{message:e.message,stack:e.stack});process.exitCode=1;}).finally(async()=>{
 if(prepared&&!finishedArm&&current&&!current.ended){emit('FIXTURE_REVIEW_REQUIRED','Partial preparation retained; inspect this disposable account before retrying');}
 for(const s of clients)if(!s.ended)s.c.end('full-inventory crash acceptance complete');await delay(300);log.end();
});
