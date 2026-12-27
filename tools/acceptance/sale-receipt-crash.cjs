// Disposable localhost ONLY. Requires the separate NativeSaleCheckpointGate test addon.
// The arm stage proves native receipt+empty inventory while SQL remains DEBIT_INTENT.
// Force-stop only the verified fixture Java PID, then restart the SAME production artifact.
const fs=require('node:fs'),path=require('node:path'),assert=require('node:assert/strict');
const {DatabaseSync}=require('node:sqlite');
const [stage,platform]=process.argv.slice(2),ports={paper:25579,folia:25580};
if(!ports[platform]||!['arm','verify'].includes(stage))throw Error('Use arm|verify paper|folia');
const deps=process.env.EDX_CLIENT_DEPENDENCIES;if(!deps)throw Error('Set EDX_CLIENT_DEPENDENCIES');
const mc=require(path.join(deps,'minecraft-protocol')),nbt=require(path.join(deps,'prismarine-nbt'));
const data=require(path.join(deps,'minecraft-data'))('1.21.11');
const root=path.join('C:/Users/ZenBook/.codex/tmp/edx-native-20260915',platform);
const evidence=path.resolve(__dirname,'../../private/build-20261009-reliability/native');fs.mkdirSync(evidence,{recursive:true});
const run=process.env.EDX_RECEIPT_RUN||'checkpoint';if(!/^[a-z0-9-]{1,32}$/.test(run))throw Error('Invalid evidence run label');
const manifestFile=path.join(evidence,`${platform}-receipt-${run}-manifest.json`);
if(stage==='arm'&&fs.existsSync(manifestFile))throw Error('Preserve prior crash evidence');
const log=fs.createWriteStream(path.join(evidence,`${platform}-receipt-${stage}-${Date.now()}.jsonl`),{flags:'wx'});
const emit=(event,value)=>{const line=JSON.stringify({at:Date.now(),event,value});log.write(line+'\n');console.log(line);};
const delay=ms=>new Promise(r=>setTimeout(r,ms));
const flatten=x=>typeof x==='string'?x:Array.isArray(x)?x.map(flatten).join(''):x&&typeof x==='object'?(x.text||x['']||'')+flatten(x.extra||[])+(x.translate||''):'';
const abc='abcdefghijklmnopqrstuvwxyz',caps='ᴀʙᴄᴅᴇꜰɢʜɪᴊᴋʟᴍɴᴏᴘǫʀsᴛᴜᴠᴡxʏᴢ';
const fold=x=>flatten(x).toLowerCase().replace(/[ᴀʙᴄᴅᴇꜰғɢʜɪᴊᴋʟᴍɴᴏᴘǫʀᴛᴜᴠᴡʏᴢ]/g,c=>c==='ғ'?'f':abc[caps.indexOf(c)]);
const owner='350f43d8-fbab-30ea-bc53-56ce4e1a1338',clients=[];
function snapshot(){const db=new DatabaseSync(path.join(root,'plugins/EssentialsDX/data',platform==='folia'?'economy.sqlite':'economy.yml.sqlite'),{readOnly:true});try{return {
 balance:db.prepare('SELECT balance FROM edx_accounts WHERE id=?').get(owner)?.balance,
 sales:db.prepare('SELECT id,state,amount FROM edx_sales WHERE player_id=? ORDER BY created_at,id').all(owner),
 credits:db.prepare("SELECT id FROM edx_transactions WHERE target_id=? AND action='DEPOSIT'").all(owner)
 };}finally{db.close();}}
async function native(){return nbt.simplify((await nbt.parse(fs.readFileSync(path.join(root,'world/playerdata',owner+'.dat')))).parsed);}
function receipt(player){return player.BukkitValues?.['essentialsdx:sale_inventory_checkpoint_v1'];}
function connect(){const client=mc.createClient({host:'127.0.0.1',port:ports[platform],username:'DXRegion2',auth:'offline',version:'1.21.11',clientSettings:{viewDistance:2}});
 const s={client,ready:false,ended:false,messages:[],items:[],contents:[],window:null,seq:0,state:0};clients.push(s);
 client.on('position',p=>{client.write('teleport_confirm',{teleportId:p.teleportId});if(!s.ready){client.write('player_loaded',{});s.ready=true;}});
 client.on('chunk_batch_finished',()=>client.write('chunk_batch_received',{chunksPerTick:8}));
 client.on('open_window',p=>{s.window=p.windowId;s.seq++;s.contents=[];});
 client.on('window_items',p=>{if(p.windowId===0)s.items=p.items;if(p.windowId===s.window){s.contents=p.items;s.state=p.stateId;}});
 client.on('set_slot',p=>{if(p.windowId===0)s.items[p.slot]=p.item;if(p.windowId===s.window){s.contents[p.slot]=p.item;s.state=p.stateId;}});
 client.on('set_player_inventory',p=>{if(p.slotId>=0&&p.slotId<36)s.items[p.slotId<9?p.slotId+36:p.slotId]=p.contents;});
 client.on('system_chat',p=>{let raw;try{raw=nbt.simplify(p.content);}catch{raw=p.content;}const text=fold(raw);s.messages.push(text);emit('CHAT',text);});
 client.on('error',e=>emit('CLIENT_ERROR',e.message));client.on('end',()=>s.ended=true);return s;}
async function wait(predicate,label,timeout=15000){const start=Date.now();while(!await predicate()){if(Date.now()-start>timeout)throw Error('Timeout: '+label);await delay(25);}}
async function login(){const s=connect();await wait(()=>s.ready,'login');await delay(1300);return s;}
async function command(s,text,predicate){const from=s.messages.length;s.client.chat(text);emit('COMMAND',text);if(predicate)await wait(()=>s.messages.slice(from).some(predicate),text);else await delay(500);}
async function click(s,slot){s.client.write('window_click',{windowId:s.window,stateId:s.state,slot,mouseButton:0,mode:0,changedSlots:[],cursorItem:null});await delay(350);}
(async()=>{
 const s=await login();
 if(stage==='verify'){
  const manifest=JSON.parse(fs.readFileSync(manifestFile,'utf8'));
  await wait(()=>snapshot().sales.find(r=>r.id===manifest.id)?.state==='COMPLETE','positive-receipt recovery');
  function verified(){const current=snapshot();assert.equal(Number(current.balance),1400);assert.equal(current.credits.filter(t=>t.id===manifest.id).length,1);assert(!s.items.some(i=>i?.itemCount));}
  verified();s.client.end('first recovery login');await wait(()=>s.ended,'logout');await delay(700);
  const again=await login();const state=snapshot();assert.equal(Number(state.balance),1400);assert.equal(state.credits.filter(t=>t.id===manifest.id).length,1);assert(!again.items.some(i=>i?.itemCount));
  assert.equal(receipt(await native()),manifest.id);
  await command(again,'/eco take DXRegion2 400',t=>t.includes('completed')&&t.includes('1000.00'));
  emit('PASS',{platform,stage,id:manifest.id,checks:['DEBIT_INTENT-reconciled-from-native-receipt','single-SQL-credit','empty-native-inventory','second-login-no-replay','fixture-balance-restored']});return;
 }
 assert.equal(Number(snapshot().balance),1000);
 await command(s,'/clearinventory DXRegion2',t=>t.includes('confirm'));
 await command(s,'/clearinventory DXRegion2 confirm',t=>t.includes('inventory cleared'));
 await command(s,'/give DXRegion2 diamond 4');await wait(()=>s.items[36]?.itemCount===4&&s.items[36]?.itemId===data.itemsByName.diamond.id,'four diamonds');
 const previous=snapshot().sales.map(r=>r.id),seq=s.seq;await command(s,'/sell');await wait(()=>s.seq>seq&&s.contents.length>=54,'selection menu');
 await click(s,81);assert.equal(s.contents[10]?.itemCount,4);
 await command(s,'/edxsalegate arm',t=>t.includes('gate armed'));await click(s,48);
 let found;await wait(async()=>{const p=await native(),state=snapshot(),id=receipt(p);found=state.sales.find(r=>r.id===id&&!previous.includes(id));
  return found?.state==='DEBIT_INTENT'&&p.Inventory.length===0&&Number(state.balance)===1000;},'native receipt + intent before SQL completion',4000);
 const manifest={platform,id:found.id,state:found.state,amount:found.amount,nativeInventory:[],balanceBeforeCredit:1000};
 fs.writeFileSync(manifestFile,JSON.stringify(manifest,null,2),{flag:'wx'});emit('CRASH_READY',manifest);
 await wait(()=>s.ended,'operator force-stop only fixture Java PID',120000);emit('PASS',{platform,stage,id:found.id});
})().catch(e=>{emit('FAIL',{message:e.message,stack:e.stack});process.exitCode=1;}).finally(async()=>{clients.forEach(s=>{if(!s.ended)s.client.end('receipt test complete');});await delay(300);log.end();});
