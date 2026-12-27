// DISPOSABLE LOOPBACK FIXTURES ONLY. Real native inventory + narrowly scoped SQL faults.
// No test addon or production fault hook. Preserve every manifest/proof; never ship this tool.
const fs=require('node:fs'),path=require('node:path'),net=require('node:net'),crypto=require('node:crypto'),assert=require('node:assert/strict');
const {DatabaseSync}=require('node:sqlite');
const [stage,platform,scenario,run]=process.argv.slice(2),ports={paper:25579,folia:25580};
if(!ports[platform]||!['prepare','arm','checkpoint','verify','resume-cancel'].includes(stage)||!['intent-abort','credit-abort'].includes(scenario)||!/^[a-z0-9-]{1,24}$/.test(run||''))
  throw Error('Use prepare|arm|checkpoint|verify paper|folia intent-abort|credit-abort unique-run');
const root=path.join('C:/Users/ZenBook/.codex/tmp/edx-native-20260915',platform),owner='350f43d8-fbab-30ea-bc53-56ce4e1a1338';
const database=path.join(root,'plugins/EssentialsDX/data',platform==='paper'?'economy.yml.sqlite':'economy.sqlite');
const folder=path.resolve(__dirname,'../../private/acceptance-20261015-boundaries/native');fs.mkdirSync(folder,{recursive:true});
const prefix=`${platform}-${scenario}-${run}`,manifestFile=path.join(folder,prefix+'-manifest.json'),proofFile=path.join(folder,prefix+'-proof.json');
const log=fs.createWriteStream(path.join(folder,`${prefix}-${stage}-${Date.now()}.jsonl`),{flags:'wx'});
const json=x=>JSON.stringify(x,(_,v)=>typeof v==='bigint'?v.toString():v);
const canonical=x=>typeof x==='bigint'?x.toString():Array.isArray(x)?x.map(canonical):x&&typeof x==='object'?Object.fromEntries(Object.keys(x).sort().map(k=>[k,canonical(x[k])])):x;
const hash=x=>crypto.createHash('sha256').update(json(canonical(x))).digest('hex');
const fileHash=file=>crypto.createHash('sha256').update(fs.readFileSync(file)).digest('hex');
const artifact=path.join(root,'plugins/EssentialsDX-0.2.12.jar');
const candidate=path.resolve(__dirname,'../../private/build-20261015-boundaries/EssentialsDX-0.2.12.jar');
const emit=(event,value)=>{const line=json({at:Date.now(),event,value});log.write(line+'\n');console.log(line);};
const delay=ms=>new Promise(resolve=>setTimeout(resolve,ms));
async function stopped(){await new Promise((resolve,reject)=>{const socket=net.connect({host:'127.0.0.1',port:ports[platform]});socket.setTimeout(3000);
  socket.once('connect',()=>{socket.destroy();reject(Error('Stop fixture first'));});socket.once('timeout',()=>{socket.destroy();reject(Error('Cannot verify stopped fixture'));});
  socket.once('error',e=>e.code==='ECONNREFUSED'?resolve():reject(e));});}
function read(){const db=new DatabaseSync(database,{readOnly:true});try{return {
  balance:db.prepare('SELECT balance FROM edx_accounts WHERE id=?').get(owner).balance,
  sales:db.prepare('SELECT id,state,amount FROM edx_sales WHERE player_id=? ORDER BY created_at,id').all(owner),
  credits:db.prepare("SELECT id FROM edx_transactions WHERE target_id=? AND action='DEPOSIT'").all(owner),
  audits:db.prepare('SELECT sale_id,actor_id,outcome FROM edx_sale_recovery_audit').all()
};}finally{db.close();}}
const deps=process.env.EDX_CLIENT_DEPENDENCIES;if(!deps)throw Error('Set EDX_CLIENT_DEPENDENCIES');
const nbt=require(path.join(deps,'prismarine-nbt')),mc=require(path.join(deps,'minecraft-protocol')),data=require(path.join(deps,'minecraft-data'))('1.21.11');
async function native(){return nbt.simplify((await nbt.parse(fs.readFileSync(path.join(root,'world/playerdata',owner+'.dat')))).parsed);}
const receipt=player=>player.BukkitValues?.['essentialsdx:sale_inventory_checkpoint_v1'];
const abc='abcdefghijklmnopqrstuvwxyz',caps='ᴀʙᴄᴅᴇꜰɢʜɪᴊᴋʟᴍɴᴏᴘǫʀsᴛᴜᴠᴡxʏᴢ';
const plain=x=>typeof x==='string'?x:Array.isArray(x)?x.map(plain).join(''):x&&typeof x==='object'?(x.text||x['']||x.translate||'')+plain(x.extra||[]):'';
const fold=x=>plain(x).toLowerCase().replace(/[ᴀʙᴄᴅᴇꜰғɢʜɪᴊᴋʟᴍɴᴏᴘǫʀᴛᴜᴠᴡʏᴢ]/g,c=>c==='ғ'?'f':abc[caps.indexOf(c)]);
const clients=[];
function connect(){const c=mc.createClient({host:'127.0.0.1',port:ports[platform],username:'DXRegion2',auth:'offline',version:'1.21.11',clientSettings:{viewDistance:2}});
  const s={c,ready:false,health:null,loading:true,ended:false,messages:[],items:[],menu:[],window:null,sequence:0,state:0};clients.push(s);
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
(async()=>{
  const properties=fs.readFileSync(path.join(root,'server.properties'),'utf8');
  assert.match(properties,/^server-ip=127\.0\.0\.1\s*$/m);assert.match(properties,new RegExp(`^server-port=${ports[platform]}\\s*$`,'m'));
  assert.equal(fileHash(artifact),fileHash(candidate),'Installed exact candidate required');
  if(stage==='prepare'){
    await stopped();assert(!fs.existsSync(manifestFile),'Preserve old evidence');const state=read();
    assert.equal(Number(state.balance),1000);assert(state.sales.every(row=>['COMPLETE','CANCELLED'].includes(row.state)));
    assert.deepEqual((await native()).Inventory,[],'Refuse unrelated test inventory');
    const db=new DatabaseSync(database);try{
      assert.equal(db.prepare("SELECT COUNT(*) n FROM sqlite_master WHERE type='trigger' AND name='edx_disposable_sale_boundary'").get().n,0);
      const manifest={platform,scenario,run,artifactSha256:fileHash(artifact),previousSaleIds:state.sales.map(row=>row.id),preparedAt:Date.now()};
      fs.writeFileSync(manifestFile,json(manifest),{flag:'wx'});
      const statement=scenario==='intent-abort'
        ? `CREATE TRIGGER edx_disposable_sale_boundary BEFORE UPDATE OF state ON edx_sales WHEN NEW.player_id='${owner}' AND NEW.state='DEBIT_INTENT' BEGIN SELECT RAISE(ABORT,'DISPOSABLE_INTENT_ABORT'); END`
        : `CREATE TRIGGER edx_disposable_sale_boundary BEFORE INSERT ON edx_transactions WHEN NEW.source_id='${owner}' AND NEW.action='DEPOSIT' AND EXISTS(SELECT 1 FROM edx_sales WHERE id=NEW.id AND player_id='${owner}' AND state='ITEMS_SAVED') BEGIN SELECT RAISE(ABORT,'DISPOSABLE_CREDIT_ABORT'); END`;
      db.exec(statement);emit('PREPARED',{platform,scenario,run,artifactSha256:manifest.artifactSha256,previousSales:manifest.previousSaleIds.length});
    }finally{db.close();}return;
  }
  const manifest=JSON.parse(fs.readFileSync(manifestFile,'utf8'));assert.equal(fileHash(artifact),manifest.artifactSha256);
  if(stage==='checkpoint'){
    await stopped();const proof=JSON.parse(fs.readFileSync(proofFile,'utf8')),state=read(),saved=await native();
    assert.equal(state.sales.find(row=>row.id===proof.id)?.state,proof.state);assert.equal(Number(state.balance),1000);
    assert(!state.credits.some(row=>row.id===proof.id));assert.equal(hash(saved.Inventory),proof.nativeInventorySha256);
    const db=new DatabaseSync(database);try{assert.equal(db.prepare('PRAGMA integrity_check').get().integrity_check,'ok');
      db.exec('DROP TRIGGER edx_disposable_sale_boundary');
    }finally{db.close();}emit('CHECKPOINT_PASS',{...proof,temporaryTriggerRemoved:true});return;
  }
  let s=await login();
  if(stage==='verify'||stage==='resume-cancel'){
    const proof=JSON.parse(fs.readFileSync(proofFile,'utf8'));
    const resuming=stage==='resume-cancel';
    if(resuming){assert.equal(scenario,'intent-abort');emit('RESUMING_CONFIRMED_CANCELLATION_CLEANUP',proof.id);}
    if(scenario==='credit-abort')await wait(()=>read().sales.find(row=>row.id===proof.id)?.state==='COMPLETE'&&Number(read().balance)===1400,'positive receipt replay');
    else {assert.equal(read().sales.find(row=>row.id===proof.id)?.state,resuming?'CANCELLED':'PREPARED');assert.equal(Number(read().balance),1000);}
    assert.equal(hash((await native()).Inventory),proof.nativeInventorySha256);assert.equal(count(s,'barrier'),2176);
    assert.equal(count(s,'diamond'),scenario==='credit-abort'?4:8);
    s.c.end('first boundary recovery login');await wait(()=>s.ended,'logout');await delay(900);s=await login();
    assert.equal(hash((await native()).Inventory),proof.nativeInventorySha256);assert.equal(Number(read().balance),scenario==='credit-abort'?1400:1000);
    assert.equal(read().credits.filter(row=>row.id===proof.id).length,scenario==='credit-abort'?1:0);
    if(scenario==='intent-abort'){
      if(!resuming){
        await command(s,`/edx storage cancel ${proof.id}`,t=>t.includes('confirm within'));
        assert.equal(read().sales.find(row=>row.id===proof.id).state,'PREPARED');
        await command(s,`/edx storage cancel ${proof.id} confirm`,t=>t.includes('cancelled and audited'));
      }
      const audited=read();assert.equal(audited.sales.find(row=>row.id===proof.id).state,'CANCELLED');
      assert.equal(Number(audited.balance),1000);assert.equal(hash((await native()).Inventory),proof.nativeInventorySha256);
      assert.deepEqual(audited.audits.filter(row=>row.sale_id===proof.id).map(row=>({...row})),[{sale_id:proof.id,actor_id:owner,outcome:'CANCELLED_UNSTARTED'}]);
      s.c.write('held_item_slot',{slotId:1});await delay(150);
      await command(s,'/sell hand',t=>t.includes('sold')&&t.includes('400.00'));
      assert.equal(Number(read().balance),1400);assert.equal(count(s,'diamond'),4);
    }
    await close(s);await command(s,'/clearinventory DXRegion2',t=>t.includes('confirm'));
    await command(s,'/clearinventory DXRegion2 confirm',t=>t.includes('inventory cleared'));
    await command(s,'/eco take DXRegion2 400',t=>t.includes('completed')&&t.includes('1000.00'));
    emit(resuming?'CLEANUP_PASS':'PASS',{platform,scenario,id:proof.id,checks:['full-custom-inventory-native-crash','exact-metadata','second-login-no-replay',
      scenario==='credit-abort'?'ITEMS_SAVED-missing-credit-reconciled-once':'PREPARED-no-blind-credit-reviewed-audited-cancel-and-new-sale',
      'inventory-and-balance-restored']});return;
  }
  assert(!fs.existsSync(proofFile),'Preserve prior proof');assert(storage(s).every(i=>!i),'Refuse unrelated inventory');
  s.c.write('held_item_slot',{slotId:0});await delay(150);
  await command(s,'/item diamond 4',t=>t.includes('4')&&t.includes('diamond'));
  await command(s,'/itemname EDX_Boundary_Unpriced',t=>t.includes('name'));
  await command(s,'/lore add Native_Boundary_Metadata',t=>t.includes('lore'));
  await command(s,'/item diamond 4',t=>t.includes('4')&&t.includes('diamond'));
  await command(s,'/item barrier 2176',t=>t.includes('2176')&&t.includes('barrier'));
  await wait(()=>storage(s).filter(Boolean).length===36,'full inventory');
  s.c.end('persist native baseline');await wait(()=>s.ended,'baseline logout');await delay(900);s=await login();
  const baseline=await native();assert.equal(baseline.Inventory.length,36);
  const expected=scenario==='credit-abort'?baseline.Inventory.filter(i=>i.Slot!==1):baseline.Inventory;
  const seq=s.sequence;s.c.chat('/sell');await wait(()=>s.sequence>seq&&s.menu.length>=90,'sell selection menu');click(s,82);await delay(300);
  assert.equal(s.menu[10]?.itemCount,4);click(s,48);
  let found,saved;await wait(async()=>{const state=read();found=state.sales.find(row=>!manifest.previousSaleIds.includes(row.id));saved=await native();
    return found?.state===(scenario==='credit-abort'?'ITEMS_SAVED':'PREPARED')&&Number(state.balance)===1000&&hash(saved.Inventory)===hash(expected)
      &&(scenario==='credit-abort'?receipt(saved)===found.id:receipt(saved)!==found.id)
      &&s.messages.some(text=>text.includes(found.id)&&text.includes('review'))
      &&!state.credits.some(row=>row.id===found.id);
  },'injected SQL failure and exact native boundary');
  const proof={platform,scenario,run,id:found.id,state:found.state,amount:found.amount,artifactSha256:manifest.artifactSha256,
    nativeInventoryCount:expected.length,nativeInventorySha256:hash(saved.Inventory),balanceBeforeCredit:1000,at:Date.now()};
  fs.writeFileSync(proofFile,json(proof),{flag:'wx'});emit('CRASH_READY',proof);
  await wait(()=>s.ended,'verified fixture force-stop',120000);emit('ARM_PASS',{platform,scenario,id:found.id});
})().catch(error=>{emit('FAIL',{message:error.message,stack:error.stack});process.exitCode=1;}).finally(async()=>{
  for(const s of clients)if(!s.ended)s.c.end('native boundary acceptance finished');await delay(300);log.end();
});
