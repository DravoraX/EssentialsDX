// FIXED DISPOSABLE LOOPBACK FIXTURES ONLY. Never install this harness/helper on a live server.
// Seeds explicitly named recovery states; separately exercises a real live-sale disconnect.
// Preserves before/after databases and raw logs, then restores the isolated SQL baseline.
const fs=require('node:fs'),path=require('node:path'),net=require('node:net'),crypto=require('node:crypto'),assert=require('node:assert/strict');
const {spawn}=require('node:child_process'),{DatabaseSync}=require('node:sqlite');
const [platform]=process.argv.slice(2),ports={paper:25579,folia:25580,spigot:25583,purpur:25584};assert(ports[platform],'Choose a fixed disposable platform');
const base='C:/Users/ZenBook/.codex/tmp/edx-native-20260915',root=path.join(base,platform);
const java='C:/Users/ZenBook/.codex/tmp/edx-jdk21-20260911/runtime/jdk21.0.12_9/bin/java.exe';
const powershell='C:/Users/ZenBook/.cache/codex-runtimes/codex-primary-runtime/dependencies/native/powershell/pwsh.exe';
const expected='fc8eda6591127c45a43d131b3917ba64a970360c0fc87b406fa23ff3e86cf2cc';
const candidate=path.resolve(__dirname,'../../dist/development-20261015-staff-actions/EssentialsDX-0.2.14.jar');
const helper=path.resolve(__dirname,'../../private/acceptance-20261015-recovery-matrix/helper/NativeRecoveryMatrixFixture.jar');
const run=crypto.randomBytes(6).toString('hex'),folder=path.resolve(__dirname,`../../private/acceptance-20261015-recovery-matrix/${platform}-${run}`);
fs.mkdirSync(folder,{recursive:true});
const stream=fs.createWriteStream(path.join(folder,'events.jsonl'),{flags:'wx'});
const json=x=>JSON.stringify(x,(_,v)=>typeof v==='bigint'?v.toString():v);
const emit=(event,value)=>{const line=json({at:Date.now(),event,value});stream.write(line+'\n');console.log(line);};
const write=(file,value)=>fs.writeFileSync(path.join(folder,file),json(value),{flag:'wx'});
const delay=ms=>new Promise(resolve=>setTimeout(resolve,ms)),clients=[];
const fileHash=file=>crypto.createHash('sha256').update(fs.readFileSync(file)).digest('hex');
const canonical=x=>typeof x==='bigint'?x.toString():Array.isArray(x)?x.map(canonical):x&&typeof x==='object'?Object.fromEntries(Object.keys(x).sort().map(k=>[k,canonical(x[k])])):x;
const inventoryHash=x=>crypto.createHash('sha256').update(json(canonical([...x].sort((a,b)=>a.Slot-b.Slot)))).digest('hex');
function offline(name){const bytes=crypto.createHash('md5').update('OfflinePlayer:'+name).digest();bytes[6]=(bytes[6]&15)|48;bytes[8]=(bytes[8]&63)|128;
  const hex=bytes.toString('hex');return `${hex.slice(0,8)}-${hex.slice(8,12)}-${hex.slice(12,16)}-${hex.slice(16,20)}-${hex.slice(20)}`;}
const names=['no-receipt','malformed-receipt','unknown-receipt','wrong-owner','staff-held','cancelled','prepared','interrupted-recovery','disconnect-before-debit'];
const cases=names.map((scenario,index)=>{const name=`DXR${run.slice(0,6)}${index}`;return {scenario,name,owner:offline(name),id:crypto.randomUUID(),index};});
for(const c of cases){c.receipt=c.index===0||c.index===8?null:c.index===1?'not-a-sale-uuid':c.index===2?crypto.randomUUID():c.id;
  c.state=c.index===4?'REVIEW':c.index===5?'CANCELLED':c.index===6?'PREPARED':'DEBIT_INTENT';}
const database=path.join(root,'plugins/EssentialsDX/data',platform==='paper'?'economy.yml.sqlite':'economy.sqlite');
const installedHelper=path.join(root,'plugins/NativeRecoveryMatrixFixture.jar'),helperData=path.join(root,'plugins/NativeRecoveryMatrixFixture');
const deps=process.env.EDX_CLIENT_DEPENDENCIES;assert(deps,'Set EDX_CLIENT_DEPENDENCIES');
const nbt=require(path.join(deps,'prismarine-nbt')),mc=require(path.join(deps,'minecraft-protocol')),data=require(path.join(deps,'minecraft-data'))('1.21.11');
const abc='abcdefghijklmnopqrstuvwxyz',caps='ᴀʙᴄᴅᴇꜰɢʜɪᴊᴋʟᴍɴᴏᴘǫʀsᴛᴜᴠᴡxʏᴢ';
const plain=x=>typeof x==='string'?x:Array.isArray(x)?x.map(plain).join(''):x&&typeof x==='object'?(x.text||x['']||x.translate||'')+plain(x.extra||[]):'';
const fold=x=>plain(x).toLowerCase().replace(/[ᴀʙᴄᴅᴇꜰғɢʜɪᴊᴋʟᴍɴᴏᴘǫʀᴛᴜᴠᴡʏᴢ]/g,c=>c==='ғ'?'f':abc[caps.indexOf(c)]);
let server,baseline=false,mutated=false,passed=false,phase=0,ownedHelperJar=false,ownedHelperData=false;
async function wait(test,label,ms=30000){const start=Date.now();while(!await test()){if(Date.now()-start>ms)throw Error('Timeout: '+label);await delay(25);}}
async function stopped(){await new Promise((resolve,reject)=>{const s=net.connect({host:'127.0.0.1',port:ports[platform]});s.setTimeout(3000);
  s.once('connect',()=>{s.destroy();reject(Error('Stop disposable fixture first'));});s.once('timeout',()=>{s.destroy();reject(Error('Cannot verify stopped port'));});
  s.once('error',e=>e.code==='ECONNREFUSED'?resolve():reject(e));});}
function sql(action,readOnly=true){const db=new DatabaseSync(database,{readOnly,timeout:5000});try{return action(db);}finally{db.close();}}
function state(){return sql(db=>({accounts:db.prepare('SELECT id,name,balance FROM edx_accounts ORDER BY id').all().map(x=>({...x})),
  sales:db.prepare('SELECT id,player_id,state,amount FROM edx_sales ORDER BY id').all().map(x=>({...x})),
  credits:db.prepare("SELECT id,source_id,target_id,amount,successful FROM edx_transactions WHERE action='DEPOSIT' ORDER BY id").all().map(x=>({...x})),
  audits:db.prepare('SELECT * FROM edx_sale_recovery_audit ORDER BY id').all().map(x=>({...x}))}));}
const balance=(snapshot,c)=>Number(snapshot.accounts.find(x=>x.id===c.owner)?.balance);
const sale=(snapshot,c)=>snapshot.sales.find(x=>x.id===c.id);
const credits=(snapshot,c)=>snapshot.credits.filter(x=>x.id===c.id);
async function native(c){return nbt.simplify((await nbt.parse(fs.readFileSync(path.join(root,'world/playerdata',c.owner+'.dat')))).parsed);}
const receipt=saved=>saved.BukkitValues?.['essentialsdx:sale_inventory_checkpoint_v1'];
function assertNative(c,saved,expectedCount){assert.equal(saved.Inventory.length,expectedCount,c.scenario+' stack count');
  assert.equal(saved.Inventory.filter(x=>x.id==='minecraft:barrier').reduce((n,x)=>n+x.count,0),2176,c.scenario+' barriers');
  assert.equal(saved.Inventory.filter(x=>x.id==='minecraft:diamond').reduce((n,x)=>n+x.count,0),expectedCount===36?8:4,c.scenario+' diamonds');
  assert.equal(receipt(saved),c.receipt===null?undefined:c.receipt,c.scenario+' exact receipt');
  const custom=saved.Inventory.find(x=>x.Slot===0);assert(custom?.components?.['minecraft:custom_name'],'Custom item name missing');
  assert(custom?.components?.['minecraft:lore'],'Custom item lore missing');
  if(c.nativeHash)assert.equal(inventoryHash(saved.Inventory),c.nativeHash,c.scenario+' exact retained inventory');
  else c.nativeHash=inventoryHash(saved.Inventory);}
async function login(c){const client=mc.createClient({host:'127.0.0.1',port:ports[platform],username:c.name,auth:'offline',version:'1.21.11',clientSettings:{viewDistance:2}});
  const s={client,c,ready:false,loading:true,ended:false,health:0,items:[],messages:[]};clients.push(s);
  client.on('position',p=>{client.write('teleport_confirm',{teleportId:p.teleportId});if(s.loading){client.write('player_loaded',{});s.loading=false;}s.ready=true;});
  client.on('respawn',()=>s.loading=true);client.on('update_health',p=>{s.health=p.health;});
  client.on('chunk_batch_finished',()=>client.write('chunk_batch_received',{chunksPerTick:8}));
  client.on('window_items',p=>{if(p.windowId===0)s.items=p.items;});
  client.on('set_slot',p=>{if(p.windowId===0)s.items[p.slot]=p.item;});
  client.on('set_player_inventory',p=>{if(p.slotId>=0&&p.slotId<36)s.items[p.slotId<9?p.slotId+36:p.slotId]=p.contents;});
  client.on('system_chat',p=>{const text=fold(nbt.simplify(p.content));s.messages.push(text);emit('CHAT',{name:c.name,text});});
  client.on('error',e=>emit('CLIENT_ERROR',{name:c.name,message:e.message}));client.on('end',reason=>{s.ended=true;emit('END',{name:c.name,reason});});
  await wait(()=>{if(s.ended)throw Error(c.scenario+' disconnected during login');return s.ready&&s.health>0&&s.items.length>=45;},c.scenario+' native inventory login',60000);
  await delay(800);return s;}
async function logout(s){s.client.end('native matrix checkpoint logout');await wait(()=>s.ended,'client logout');await delay(600);}
async function command(s,text,predicate){const from=s.messages.length;emit('COMMAND',{name:s.c.name,text});s.client.chat(text);
  await wait(()=>s.messages.slice(from).some(predicate),text);await delay(100);}
async function boot(){await stopped();phase++;const log=fs.createWriteStream(path.join(folder,`server-${phase}.log`),{flags:'wx'});
  const child=spawn(java,['-Xms256M','-Xmx1024M','-jar','server.jar','--nogui'],{cwd:root,windowsHide:true,stdio:['pipe','pipe','pipe']});
  const s={child,ended:false,exit:null,tail:'',all:'',log};server=s;
  const output=b=>{log.write(b);s.all+=String(b);s.tail=(s.tail+String(b)).slice(-2000);};child.stdout.on('data',output);child.stderr.on('data',output);
  child.once('error',e=>{s.error=e;s.ended=true;});child.once('close',code=>{s.ended=true;s.exit=code;log.end();});
  emit('BOOT',{platform,pid:child.pid,phase});await wait(()=>{if(s.ended)throw s.error||Error('Java exited before startup');return s.tail.includes('Done (');},'server startup',180000);
  assert(s.all.includes('Enabling NativeRecoveryMatrixFixture'),'Private test helper did not enable');return s;}
async function cleanStop(){if(!server||server.ended)return;
  emit('STOP',{platform,pid:server.child.pid});server.child.stdin.write('stop\n');await wait(()=>server.ended,'clean Java exit',60000);
  assert.equal(server.exit,0,'Clean stop exit');await stopped();}
async function childCommand(exe,args){const child=spawn(exe,args,{windowsHide:true,stdio:['ignore','pipe','pipe']});let output='';
  child.stdout.on('data',b=>output+=b);child.stderr.on('data',b=>output+=b);const code=await new Promise((resolve,reject)=>{child.once('error',reject);child.once('close',resolve);});
  assert.equal(code,0,output);emit('CHILD_PASS',output.trim());return output;}
function backup(destination){sql(db=>{db.prepare('VACUUM INTO ?').run(path.join(folder,destination));},false);}
async function archiveAndRestore(){await stopped();
  if(mutated){backup('after.sqlite');write('after-state.json',state());}
  if(baseline){
    const moved=path.join(folder,'post-test-sql-files');fs.mkdirSync(moved,{recursive:true});
    for(const suffix of ['','-wal','-shm'])if(fs.existsSync(database+suffix))fs.renameSync(database+suffix,path.join(moved,path.basename(database)+suffix));
    fs.copyFileSync(path.join(folder,'before.sqlite'),database,fs.constants.COPYFILE_EXCL);
    assert.deepEqual(state(),JSON.parse(fs.readFileSync(path.join(folder,'before-state.json'),'utf8')),'SQL baseline restoration');
    emit('RESTORED_SQL_BASELINE',{platform,backupSha256:fileHash(path.join(folder,'before.sqlite'))});
  }
  const removed=path.join(folder,'removed-addons');fs.mkdirSync(removed,{recursive:true});
  if(ownedHelperJar)for(const file of [installedHelper,path.join(root,'plugins/.paper-remapped/NativeRecoveryMatrixFixture.jar')])
    if(fs.existsSync(file))fs.renameSync(file,path.join(removed,file.includes('.paper-remapped')?'remapped-helper.jar':'helper.jar'));
  if(ownedHelperData&&fs.existsSync(helperData))fs.renameSync(helperData,path.join(removed,'helper-data'));
  for(const c of cases)for(const suffix of ['.dat','.dat_old']){
    const file=path.join(root,'world/playerdata',c.owner+suffix);if(fs.existsSync(file))fs.copyFileSync(file,path.join(folder,c.name+suffix),fs.constants.COPYFILE_EXCL);}
}
(async()=>{
  await stopped();assert.equal(fileHash(candidate),expected);assert.equal(fileHash(path.join(root,'plugins/EssentialsDX-0.2.14.jar')),expected);
  assert.match(fs.readFileSync(path.join(root,'server.properties'),'utf8'),/^server-ip=127\.0\.0\.1\s*$/m);
  assert.match(fs.readFileSync(path.join(root,'server.properties'),'utf8'),new RegExp(`^server-port=${ports[platform]}\\s*$`,'m'));
  assert.match(fs.readFileSync(path.join(root,'eula.txt'),'utf8'),/^eula=true\s*$/m);
  await childCommand(powershell,['-NoProfile','-NonInteractive','-Command',"$ErrorActionPreference='Stop'; Get-Command Get-FileHash,Get-NetTCPConnection,Get-CimInstance,Stop-Process | Select-Object -ExpandProperty Name"]);
  assert(fs.existsSync(helper));assert(!fs.existsSync(installedHelper)&&!fs.existsSync(helperData),'Remove previous private helper before a new test');
  const previous=state();assert(previous.sales.every(s=>['COMPLETE','CANCELLED'].includes(s.state)),'Preexisting unresolved sales');
  const other=offline('DXRegion3');assert(previous.accounts.some(x=>x.id===other&&Number(x.balance)===1000),'Expected existing other owner');
  for(const c of cases){assert(!previous.accounts.some(x=>x.id===c.owner));assert(!fs.existsSync(path.join(root,'world/playerdata',c.owner+'.dat')),'Fresh unique test identities required');}
  backup('before.sqlite');write('before-state.json',previous);baseline=true;
  const manifest={platform,run,artifactSha256:expected,helperSha256:fileHash(helper),cases,otherOwner:other};write('manifest.json',manifest);
  const sample=sql(db=>db.prepare("SELECT items FROM edx_sales WHERE state='COMPLETE' AND amount IN ('400','400.00') LIMIT 1").get()?.items);
  assert(sample&&/diamond/i.test(sample),'A real prior serialized diamond quote is required');
  mutated=true;sql(db=>{db.exec('BEGIN IMMEDIATE');try{
    for(const c of cases){db.prepare('INSERT INTO edx_accounts(id,name,balance) VALUES(?,?,?)').run(c.owner,c.name,'1000.00');
      if(c.index!==8)db.prepare('INSERT INTO edx_sales(id,player_id,player_name,items,amount,state,created_at) VALUES(?,?,?,?,?,?,?)')
        .run(c.id,c.index===3?other:c.owner,c.index===3?'DXRegion3':c.name,sample,'400.00',c.state,Date.now());}
    db.exec(`CREATE TRIGGER edx_disposable_sale_boundary BEFORE INSERT ON edx_transactions WHEN NEW.id='${cases[7].id}' BEGIN SELECT RAISE(ABORT,'DISPOSABLE_RECOVERY_CREDIT_ABORT'); END`);
    db.exec('COMMIT');}catch(e){db.exec('ROLLBACK');throw e;}},false);
  fs.mkdirSync(helperData);ownedHelperData=true;fs.writeFileSync(path.join(helperData,'matrix.properties'),cases.map(c=>`${c.name}.case=${c.scenario}\n${c.receipt===null?'':c.name+'.receipt='+c.receipt+'\n'}`).join(''),{flag:'wx'});
  fs.copyFileSync(helper,installedHelper,fs.constants.COPYFILE_EXCL);ownedHelperJar=true;
  await boot();
  for(const c of cases.slice(0,7)){
    for(let attempt=0;attempt<2;attempt++){
      const s=await login(c);assert.equal(s.items[36]?.itemCount,4);assert.equal(s.items[37]?.itemCount,4);
      assertNative(c,await native(c),36);
      if(attempt===1&&[0,1,2,4,6].includes(c.index))await command(s,'/sell hand',t=>t.includes('earlier sale requires recovery'));
      await logout(s);assertNative(c,await native(c),36);
      const current=state();assert.equal(sale(current,c).state,c.state);assert.equal(balance(current,c),1000);assert.equal(credits(current,c).length,0);
      assert.equal(Number(current.accounts.find(x=>x.id===other).balance),1000,'Foreign owner was not credited');
      assert.equal(current.sales.length,previous.sales.length+8,'Blocked sale did not reserve/overwrite a new receipt');
    }
    emit('CASE_PASS',{platform,scenario:c.scenario,logins:2,inventorySha256:c.nativeHash,state:c.state,credits:0});
  }
  const disconnect=cases[8];let s=await login(disconnect);assertNative(disconnect,await native(disconnect),36);
  s.client.chat('/edxrecoveryprobe disconnect');await wait(()=>s.ended,'native pre-debit disconnect');
  let aborted;await wait(()=>{aborted=state().sales.filter(x=>x.player_id===disconnect.owner);return aborted.length===1&&aborted[0].state==='CANCELLED';},'retired-owner cancellation');
  assert(server.all.includes('MATRIX_DISCONNECT_AT_INTENT '+aborted[0].id),'Actual real-sale intent was observed');
  assert.equal(balance(state(),disconnect),1000);assert(!state().credits.some(x=>x.id===aborted[0].id));assertNative(disconnect,await native(disconnect),36);
  s=await login(disconnect);assertNative(disconnect,await native(disconnect),36);
  await command(s,'/sell hand',t=>t.includes('sold')&&t.includes('400.00'));await logout(s);
  const successful=state().sales.filter(x=>x.player_id===disconnect.owner&&x.state==='COMPLETE');assert.equal(successful.length,1);
  assert.equal(balance(state(),disconnect),1400);assert.equal(state().credits.filter(x=>x.id===successful[0].id).length,1);
  emit('CASE_PASS',{platform,scenario:disconnect.scenario,cancelledSale:aborted[0].id,retrySale:successful[0].id,checks:['native-36-stacks-retained','no-original-credit','fresh-sale-admission-released','one-retry-credit']});
  const recovering=cases[7];
  for(let attempt=0;attempt<2;attempt++){
    s=await login(recovering);assertNative(recovering,await native(recovering),35);
    await wait(()=>sale(state(),recovering).state==='ITEMS_SAVED','recovery advanced intent before credit failure');
    await wait(()=>(server.all.match(/Native sale receipt recovery failed/g)||[]).length>=attempt+1,'production recovery failure log');
    assert.equal(balance(state(),recovering),1000);assert.equal(credits(state(),recovering).length,0);
    if(attempt===0)await logout(s);
  }
  const saved=await native(recovering),proof={platform,run,pid:server.child.pid,saleId:recovering.id,state:'ITEMS_SAVED',balance:1000,credits:0,
    inventoryCount:saved.Inventory.length,inventorySha256:inventoryHash(saved.Inventory),receipt:receipt(saved),
    failedRecoveryLogCount:(server.all.match(/Native sale receipt recovery failed/g)||[]).length,artifactSha256:expected,at:Date.now()};
  write('crash-proof.json',proof);emit('CRASH_READY',proof);
  write('force-stop-output.json',{output:await childCommand(powershell,['-NoProfile','-NonInteractive','-ExecutionPolicy','Bypass','-File',path.join(__dirname,'force-recovery-matrix.ps1'),'-Platform',platform,'-Run',run,'-FixtureProcessId',String(server.child.pid)])});
  await wait(()=>server.ended,'verified disposable JVM force exit');await stopped();assertNative(recovering,await native(recovering),35);
  assert.equal(sale(state(),recovering).state,'ITEMS_SAVED');assert.equal(balance(state(),recovering),1000);assert.equal(credits(state(),recovering).length,0);
  sql(db=>{db.exec('DROP TRIGGER edx_disposable_sale_boundary');},false);write('crash-checkpoint-state.json',state());
  await boot();
  for(let attempt=0;attempt<2;attempt++){
    s=await login(recovering);await wait(()=>sale(state(),recovering).state==='COMPLETE','recovery exactly-once completion');
    assertNative(recovering,await native(recovering),35);assert.equal(balance(state(),recovering),1400);assert.equal(credits(state(),recovering).length,1);
    const credit=credits(state(),recovering)[0];assert.equal(credit.successful,1);assert.equal(credit.source_id,recovering.owner);assert.equal(credit.target_id,recovering.owner);assert.equal(Number(credit.amount),400);
    await logout(s);assertNative(recovering,await native(recovering),35);
  }
  emit('CASE_PASS',{platform,scenario:recovering.scenario,checks:['two-native-failed-recovery-logins','verified-process-kill','same-artifact-restart','two-recovery-logins','exact-35-stacks-and-receipt','one-400-credit']});
  const final=state();assert.deepEqual(final.audits,previous.audits,'Automatic recovery must not fabricate staff review');
  for(const c of cases.slice(0,7)){assert.equal(sale(final,c).state,c.state);assert.equal(balance(final,c),1000);assert.equal(credits(final,c).length,0);}
  await cleanStop();write('final-native-assertions.json',{platform,run,artifactSha256:expected,cases,interruptedRecoveryCredit:credits(final,recovering),
    disconnectCancelledSale:aborted[0],disconnectSuccessfulRetry:successful[0],unchangedStaffAudit:true});
  passed=true;
})().catch(error=>{emit('FAIL',{message:error.message,stack:error.stack});process.exitCode=1;}).finally(async()=>{
  try{
    for(const s of clients)if(!s.ended)s.client.end('matrix final cleanup');
    await cleanStop();await archiveAndRestore();
    if(passed)emit('PASS',{platform,run,artifactSha256:expected,scenarios:cases.length,sqlBaselineRestored:true,evidence:folder});
  }catch(error){emit('CLEANUP_FAILURE',{message:error.message,stack:error.stack});process.exitCode=1;}
  stream.end();
});
