// Fixed disposable Folia only. Synthetic PREPARED row, real LuckPerms, no inventory debit.
// Requires the separate private NativeStoragePermissionFixture addon. Never ship either tool.
const fs=require('node:fs'),path=require('node:path'),net=require('node:net'),assert=require('node:assert/strict'),crypto=require('node:crypto');
const {DatabaseSync}=require('node:sqlite');
const [stage,run]=process.argv.slice(2);
if(!['prepare','run','finish'].includes(stage)||!/^[a-z0-9-]{1,24}$/.test(run||''))throw Error('Use prepare|run|finish unique-run');
const root='C:/Users/ZenBook/.codex/tmp/edx-native-20260915/folia',database=path.join(root,'plugins/EssentialsDX/data/economy.sqlite');
const owner='350f43d8-fbab-30ea-bc53-56ce4e1a1338',actor='76045f59-19b2-36f7-a1b6-35624eb84525';
const folder=path.resolve(__dirname,'../../private/acceptance-20261015-storage-admission/native');fs.mkdirSync(folder,{recursive:true});
const manifestFile=path.join(folder,`storage-permissions-${run}-manifest.json`);
const artifact=path.join(root,'plugins/EssentialsDX-0.2.13.jar'),candidate=path.resolve(__dirname,'../../private/build-20261015-storage-admission/EssentialsDX-0.2.13.jar');
const sha=file=>crypto.createHash('sha256').update(fs.readFileSync(file)).digest('hex');
const json=x=>JSON.stringify(x,(_,v)=>typeof v==='bigint'?v.toString():v);
const log=fs.createWriteStream(path.join(folder,`storage-permissions-${run}-${stage}-${Date.now()}.jsonl`),{flags:'wx'});
const emit=(event,value)=>{const line=json({at:Date.now(),event,value});log.write(line+'\n');console.log(line);};
const delay=ms=>new Promise(resolve=>setTimeout(resolve,ms));
const deps=process.env.EDX_CLIENT_DEPENDENCIES;if(!deps)throw Error('Set EDX_CLIENT_DEPENDENCIES');
const nbt=require(path.join(deps,'prismarine-nbt')),mc=require(path.join(deps,'minecraft-protocol'));
async function stopped(){await new Promise((resolve,reject)=>{const s=net.connect({host:'127.0.0.1',port:25580});s.setTimeout(3000);
  s.once('connect',()=>{s.destroy();reject(Error('Stop fixture first'));});s.once('timeout',()=>{s.destroy();reject(Error('Cannot verify stopped fixture'));});
  s.once('error',e=>e.code==='ECONNREFUSED'?resolve():reject(e));});}
async function inventoryHash(id){const player=nbt.simplify((await nbt.parse(fs.readFileSync(path.join(root,'world/playerdata',id+'.dat')))).parsed);
  return crypto.createHash('sha256').update(json(player.Inventory)).digest('hex');}
function read(id){const db=new DatabaseSync(database,{readOnly:true});try{return {
  sale:db.prepare('SELECT id,state,player_id,amount,items FROM edx_sales WHERE id=?').get(id),
  balance:db.prepare('SELECT balance FROM edx_accounts WHERE id=?').get(owner).balance,
  transactions:db.prepare('SELECT COUNT(*) n FROM edx_transactions').get().n,
  audits:db.prepare('SELECT actor_id,actor_name,outcome FROM edx_sale_recovery_audit WHERE sale_id=?').all(id).map(row=>({...row}))
};}finally{db.close();}}
const caps='ᴀʙᴄᴅᴇꜰɢʜɪᴊᴋʟᴍɴᴏᴘǫʀsᴛᴜᴠᴡxʏᴢ',abc='abcdefghijklmnopqrstuvwxyz';
const plain=x=>typeof x==='string'?x:Array.isArray(x)?x.map(plain).join(''):x&&typeof x==='object'?(x.text||x['']||x.translate||'')+plain(x.extra||[]):'';
const fold=x=>plain(x).toLowerCase().replace(/[ᴀʙᴄᴅᴇꜰғɢʜɪᴊᴋʟᴍɴᴏᴘǫʀᴛᴜᴠᴡʏᴢ]/g,c=>c==='ғ'?'f':abc[caps.indexOf(c)]);
const clients=[];let admin,setup=false;
function connect(name){const c=mc.createClient({host:'127.0.0.1',port:25580,username:name,auth:'offline',version:'1.21.11',clientSettings:{viewDistance:2}});
  const s={c,name,ready:false,health:null,loading:true,ended:false,messages:[]};clients.push(s);
  c.on('respawn',()=>s.loading=true);c.on('position',p=>{c.write('teleport_confirm',{teleportId:p.teleportId});if(s.loading){c.write('player_loaded',{});s.loading=false;}s.ready=true;});
  c.on('update_health',p=>{s.health=p.health;if(p.health<=0)c.write('client_command',{payload:0});});
  c.on('chunk_batch_finished',()=>c.write('chunk_batch_received',{chunksPerTick:8}));
  c.on('system_chat',p=>{const text=fold(nbt.simplify(p.content));s.messages.push(text);emit('CHAT',{name,text});});
  c.on('end',reason=>{s.ended=true;emit('END',{name,reason});});c.on('error',error=>emit('CLIENT_ERROR',{name,message:error.message}));return s;
}
async function wait(predicate,label,timeout=20000){const start=Date.now();while(!await predicate()){if(Date.now()-start>timeout)throw Error('Timeout: '+label);await delay(20);}}
async function login(name){const s=connect(name);await wait(()=>s.ready&&s.health>0&&!s.ended,name+' living login');return s;}
function send(s,text){emit('COMMAND',{name:s.name,text});s.c.chat(text);}
async function command(s,text,predicate){const from=s.messages.length;send(s,text);await wait(()=>{
  if(s.ended)throw Error(s.name+' disconnected during '+text);return s.messages.slice(from).some(predicate);
},text);}
async function fixture(action,expected){await command(admin,'/edxstoragefixture '+action,text=>text.includes(expected));}
async function debug(expected){const from=admin.messages.length;send(admin,'/edx debug');
  await wait(()=>admin.messages.slice(from).some(text=>text.startsWith('teleport timing:')),'complete diagnostic snapshot');
  const snapshot=admin.messages.slice(from);for(const required of expected)assert(snapshot.some(text=>required.test(text)),`Missing diagnostic ${required}`);
  return snapshot;
}
(async()=>{
  assert.match(fs.readFileSync(path.join(root,'server.properties'),'utf8'),/^server-ip=127\.0\.0\.1\s*$/m);
  assert.equal(sha(artifact),sha(candidate));
  const ops=JSON.parse(fs.readFileSync(path.join(root,'ops.json'),'utf8'));assert(!ops.some(op=>op.uuid===actor),'Actor must NOT be OP');
  if(stage==='prepare'){
    await stopped();assert(!fs.existsSync(manifestFile),'Preserve previous evidence');const id=crypto.randomUUID(),before=read(id);
    const db=new DatabaseSync(database);try{
      assert.equal(db.prepare("SELECT COUNT(*) n FROM edx_sales WHERE state NOT IN ('COMPLETE','CANCELLED')").get().n,0);
      const manifest={id,run,artifactSha256:sha(artifact),balance:before.balance,transactions:before.transactions,
        ownerInventorySha256:await inventoryHash(owner),actorInventorySha256:await inventoryHash(actor)};
      fs.writeFileSync(manifestFile,json(manifest),{flag:'wx'});
      db.prepare('INSERT INTO edx_sales(id,player_id,player_name,items,amount,state,created_at) VALUES(?,?,?,?,?,?,?)')
        .run(id,owner,'DXRegion2','# Synthetic permission fixture: no inventory debit\nitems: []\n','12.34','PREPARED',Date.now());
      emit('PREPARED',manifest);
    }finally{db.close();}return;
  }
  const manifest=JSON.parse(fs.readFileSync(manifestFile,'utf8'));assert.equal(sha(artifact),manifest.artifactSha256);
  if(stage==='finish'){
    await stopped();const current=read(manifest.id);assert.equal(current.sale.state,'CANCELLED');
    assert.equal(current.transactions,manifest.transactions);assert.equal(current.balance,manifest.balance);
    assert.deepEqual(current.audits,[{actor_id:actor,actor_name:'DXNoPerm',outcome:'CANCELLED_UNSTARTED'}]);
    assert.equal(await inventoryHash(owner),manifest.ownerInventorySha256);assert.equal(await inventoryHash(actor),manifest.actorInventorySha256);
    emit('FINISH_PASS',{id:manifest.id,balance:current.balance,moneyTransactionsUnchanged:true,nativeInventoriesUnchanged:true,audits:current.audits});return;
  }
  assert.equal(read(manifest.id).sale.state,'PREPARED');admin=await login('DXAudit');await delay(5200);const staff=await login('DXNoPerm');
  setup=true;await fixture('setup','storage_fixture_ready op=false cancel=false');
  await command(staff,`/edx storage cancel ${manifest.id}`,text=>text.includes('permission'));
  assert.equal(read(manifest.id).sale.state,'PREPARED');assert.deepEqual(read(manifest.id).audits,[]);
  emit('DENIAL_PASS','Storage access alone cannot cancel; real non-OP actor');
  await fixture('grant','storage_fixture_permission cancel=true');
  await command(staff,`/edx storage cancel ${manifest.id}`,text=>text.includes('confirm within'));
  await fixture('lock','storage_fixture_sql_locked');const lockedAt=Date.now(),confirmFrom=staff.messages.length;
  send(staff,`/edx storage cancel ${manifest.id} confirm`);
  await delay(120);await debug([/^storage admin actions: 1\/16$/,/^sql-transaction:.*queued=1 /]);
  const duplicatesFrom=staff.messages.length;
  for(let i=0;i<6;i++){send(staff,'/edx storage pending');await delay(50);}
  await wait(()=>staff.messages.slice(duplicatesFrom).filter(text=>text.includes('another storage action')).length===6,'six immediate busy rejections',1800);
  await fixture('deny','storage_fixture_permission cancel=false');
  assert(Date.now()-lockedAt<4000,'Permission test must not degenerate into the SQL busy timeout');
  await fixture('unlock','storage_fixture_sql_unlocked');
  await wait(()=>staff.messages.slice(confirmFrom).some(text=>text.includes('permission changed before cancellation')),'post-SQL permission recheck');
  assert.equal(read(manifest.id).sale.state,'PREPARED');assert.deepEqual(read(manifest.id).audits,[]);
  await debug([/^storage admin actions: 0\/16$/,/^sql-transaction:.*queued=0 /]);
  emit('REVOCATION_AND_ADMISSION_PASS',{blockedSql:true,duplicateRequestsRejected:6,noMutation:true});
  // Let vanilla's independent command-spam counter drain OUTSIDE the SQL lock.
  // Do not weaken server limits or stretch the SQL timeout to manufacture a pass.
  await delay(4000);
  await fixture('grant','storage_fixture_permission cancel=true');
  await command(staff,`/edx storage cancel ${manifest.id} confirm`,text=>text.includes('first to review'));
  assert.equal(read(manifest.id).sale.state,'PREPARED');
  await command(staff,`/edx storage cancel ${manifest.id}`,text=>text.includes('confirm within'));
  await command(staff,`/edx storage cancel ${manifest.id} confirm`,text=>text.includes('cancelled and audited'));
  const current=read(manifest.id);assert.equal(current.sale.state,'CANCELLED');assert.equal(current.balance,manifest.balance);
  assert.equal(current.transactions,manifest.transactions);assert.deepEqual(current.audits,[{actor_id:actor,actor_name:'DXNoPerm',outcome:'CANCELLED_UNSTARTED'}]);
  await fixture('restore','storage_fixture_restored op=false');setup=false;
  emit('PASS',{id:manifest.id,checks:['non-OP-real-LuckPerms','base-storage-not-cancellation','revoked-during-blocked-SQL',
    'six-duplicate-workers-rejected','admission-released','fresh-review-required','one-durable-actor-audit','no-money-change','original-nodes-restored']});
})().catch(error=>{emit('FAIL',{message:error.message,stack:error.stack});process.exitCode=1;}).finally(async()=>{
  if(setup&&admin&&!admin.ended){try{await fixture('unlock','storage_fixture_sql_unlocked');
    if(!clients.some(s=>s.name==='DXNoPerm'&&!s.ended)){await delay(5200);await login('DXNoPerm');}
    await fixture('restore','storage_fixture_restored op=false');}
    catch(error){emit('FIXTURE_REVIEW_REQUIRED',error.message);process.exitCode=1;}}
  for(const s of clients)if(!s.ended)s.c.end('storage permission acceptance complete');await delay(250);log.end();
});
