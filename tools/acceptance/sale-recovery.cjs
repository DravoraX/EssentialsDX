// Synthetic recovery-command fixtures ONLY. Not a native inventory crash test.
// prepare/finish require the disposable server stopped; run uses read-only SQL.
const fs=require('node:fs'),path=require('node:path'),net=require('node:net'),crypto=require('node:crypto'),assert=require('node:assert/strict');
const {DatabaseSync}=require('node:sqlite');
const [mode,platform]=process.argv.slice(2),ports={paper:25579,folia:25580};
if(!ports[platform]||!['prepare','run','finish'].includes(mode))throw Error('Use prepare|run|finish paper|folia');
const root=path.join('C:/Users/ZenBook/.codex/tmp/edx-native-20260915',platform);
const database=path.join(root,'plugins/EssentialsDX/data',platform==='paper'?'economy.yml.sqlite':'economy.sqlite');
const evidence=path.resolve(__dirname,'../../private/build-20261002-sales/native');
const manifest=path.join(evidence,platform+'-recovery-fixture.json');
const player='350f43d8-fbab-30ea-bc53-56ce4e1a1338';
const emit=(event,payload)=>console.log(JSON.stringify({at:Date.now(),event,payload}));
async function stopped(){await new Promise((resolve,reject)=>{
 const socket=net.connect({host:'127.0.0.1',port:ports[platform]});socket.setTimeout(3000);
 socket.once('connect',()=>{socket.destroy();reject(Error('Stop disposable fixture first'));});
 socket.once('timeout',()=>{socket.destroy();reject(Error('Cannot verify stopped fixture'));});
 socket.once('error',e=>e.code==='ECONNREFUSED'?resolve():reject(e));
});}
async function main(){
 if(mode!=='run')await stopped();
 if(mode==='prepare'){
  if(fs.existsSync(manifest))throw Error('Fixture manifest already exists; never overwrite recovery evidence');
  const fixture={eligible:crypto.randomUUID(),uncertain:crypto.randomUUID(),player,amount:'12.34'};
  const db=new DatabaseSync(database);try{
   assert.equal(Number(db.prepare('SELECT balance FROM edx_accounts WHERE id=?').get(player).balance),1000);
   db.exec('BEGIN IMMEDIATE');
   const insert=db.prepare('INSERT INTO edx_sales(id,player_id,player_name,items,amount,state,created_at) VALUES(?,?,?,?,?,?,?)');
   for(const [id,state] of [[fixture.eligible,'ITEMS_SAVED'],[fixture.uncertain,'DEBIT_INTENT']])
    insert.run(id,player,'DXRegion2','# Synthetic recovery command acceptance; no real inventory debit\nitems: []\n',fixture.amount,state,Date.now());
   fs.mkdirSync(evidence,{recursive:true});fs.writeFileSync(manifest,JSON.stringify(fixture,null,2),{flag:'wx'});
   db.exec('COMMIT');emit('PREPARED',fixture);
  }finally{db.close();}return;
 }
 const fixture=JSON.parse(fs.readFileSync(manifest,'utf8'));assert.equal(fixture.player,player);
 if(mode==='finish'){
  const db=new DatabaseSync(database);try{
   assert.equal(db.prepare('SELECT state FROM edx_sales WHERE id=?').get(fixture.eligible).state,'COMPLETE');
   assert.equal(db.prepare('SELECT id FROM edx_transactions WHERE id=?').get(fixture.uncertain),undefined);
   assert.equal(Number(db.prepare('SELECT balance FROM edx_accounts WHERE id=?').get(player).balance),1000);
   // Known synthetic row: no inventory was ever removed. Retain it as CANCELLED, never delete it.
   const changed=db.prepare("UPDATE edx_sales SET state='CANCELLED' WHERE id=? AND player_id=? AND state='DEBIT_INTENT'").run(fixture.uncertain,player);
   assert.equal(changed.changes,1);emit('FINISHED',{platform,syntheticIntentRetainedAsCancelled:fixture.uncertain});
  }finally{db.close();}return;
 }
 const deps=process.env.EDX_CLIENT_DEPENDENCIES;if(!deps)throw Error('Set EDX_CLIENT_DEPENDENCIES');
 const mc=require(path.join(deps,'minecraft-protocol')),nbt=require(path.join(deps,'prismarine-nbt'));
 const client=mc.createClient({host:'127.0.0.1',port:ports[platform],username:'DXAudit',auth:'offline',version:'1.21.11',clientSettings:{viewDistance:2}});
 const output=fs.createWriteStream(path.join(evidence,platform+'-sale-recovery.jsonl'),{flags:'wx'});
 let ready=false,ended=false;const messages=[];
 const log=(event,payload)=>{output.write(JSON.stringify({at:Date.now(),event,payload})+'\n');emit(event,payload);};
 const text=x=>typeof x==='string'?x:Array.isArray(x)?x.map(text).join(''):x&&typeof x==='object'?(x.text||x['']||x.translate||'')+text(x.with||[])+text(x.extra||[]):'';
 const small='ᴀʙᴄᴅᴇꜰɢʜɪᴊᴋʟᴍɴᴏᴘǫʀꜱᴛᴜᴠᴡxʏᴢ',ascii='abcdefghijklmnopqrstuvwxyz';
 const fold=x=>x.toLowerCase().replace(/[ᴀʙᴄᴅᴇꜰɢʜɪᴊᴋʟᴍɴᴏᴘǫʀꜱᴛᴜᴠᴡʏᴢ]/g,c=>ascii[small.indexOf(c)]).replace(/ғ/g,'f');
 const delay=ms=>new Promise(r=>setTimeout(r,ms));
 async function wait(test,label){const start=Date.now();while(!test()){if(ended||Date.now()-start>30000)throw Error('Timeout '+label);await delay(25);}}
 client.on('position',p=>{client.write('teleport_confirm',{teleportId:p.teleportId});if(!ready)client.write('player_loaded',{});ready=true;});
 client.on('chunk_batch_finished',()=>client.write('chunk_batch_received',{chunksPerTick:8}));
 client.on('system_chat',p=>{let value;try{value=nbt.simplify(p.content);}catch{value=p.content;}const message=fold(text(value));messages.push(message);log('CHAT',message);});
 client.on('end',()=>{ended=true;});client.on('error',e=>log('ERROR',e.message));
 async function command(value,match){const start=messages.length;log('COMMAND',value);client.chat(value);await wait(()=>messages.slice(start).some(match),value);await delay(350);}
 try{
  await wait(()=>ready&&client.chat,'login');await delay(2000);
  await command('/edx storage recover '+fixture.uncertain,t=>t.includes('only items_saved'));
  await command('/edx storage recover '+fixture.eligible+' confirm',t=>t.includes('first to review this exact sale'));
  await command('/edx storage recover '+fixture.eligible,t=>t.includes('confirm within 60'));
  await command('/edx storage recover '+fixture.eligible+' confirm',t=>t.includes('recovery completed'));
  await command('/edx storage recover '+fixture.eligible+' confirm',t=>t.includes('only items_saved'));
  const db=new DatabaseSync(database,{readOnly:true});try{
   assert.equal(db.prepare('SELECT state FROM edx_sales WHERE id=?').get(fixture.eligible).state,'COMPLETE');
   assert.equal(db.prepare('SELECT successful FROM edx_transactions WHERE id=?').get(fixture.eligible).successful,1);
   assert.equal(db.prepare('SELECT id FROM edx_transactions WHERE id=?').get(fixture.uncertain),undefined);
   assert.equal(Number(db.prepare('SELECT balance FROM edx_accounts WHERE id=?').get(player).balance),1012.34);
  }finally{db.close();}
  await command('/eco take DXRegion2 12.34',t=>t.includes('completed')&&t.includes('1000.00'));
  log('PASS',{platform,checks:['uncertain-intent-denied','review-required','confirmed-credit','replay-denied','durable-credit-and-state','fixture-balance-restored'],synthetic:true});
 }finally{client.end('recovery command acceptance complete');await delay(500);output.end();}
}
main().catch(e=>{emit('FAIL',{message:e.message,stack:e.stack});process.exitCode=1;});
