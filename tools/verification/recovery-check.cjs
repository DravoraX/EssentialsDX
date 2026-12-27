// Local verification only. Never distributed in the plugin. Node 24 + compiled
// FileRecoveryFixture required. Prepare refuses to run against a listening server.
const fs=require('node:fs'),path=require('node:path'),net=require('node:net');
const {spawnSync}=require('node:child_process'),{createHash}=require('node:crypto');
const {DatabaseSync}=require('node:sqlite'),assert=require('node:assert/strict');
const [action,platform,evidenceName]=process.argv.slice(2);
if(!['prepare','verify'].includes(action)||!['folia','paper'].includes(platform))throw Error('prepare|verify folia|paper [evidence filename]');
const base='C:/Users/ZenBook/.codex/tmp/edx-native-20260915';
const root=path.join(base,platform,'plugins/EssentialsDX');
const repo=path.resolve(__dirname,'../..'),evidence=path.join(repo,'private/build-20260924-recovery/native');
const hash=file=>createHash('sha256').update(fs.readFileSync(file)).digest('hex');
const relative=['modules/spawn/config.yml','appearance.yml','data/locations.yml'];
const snapshot=()=>Object.fromEntries(relative.map(file=>[file,hash(path.join(root,file))]));
const db=()=>new DatabaseSync(path.join(root,'recovery/file-transactions.sqlite'),{readOnly:true});
async function stopped(){
  await new Promise((resolve,reject)=>{
    const socket=net.connect({host:'127.0.0.1',port:platform==='folia'?25580:25579});
    socket.setTimeout(3000);
    socket.once('connect',()=>{socket.destroy();reject(Error('Stop the fixture server before preparing an interruption'));});
    socket.once('timeout',()=>{socket.destroy();reject(Error('Cannot establish that fixture is stopped'));});
    socket.once('error',error=>error.code==='ECONNREFUSED'?resolve():reject(error));
  });
}
(async()=>{
  if(action==='prepare'){
    await stopped();
    const before=snapshot(),checkpoint=platform==='folia'?'REPLACED_FILE:0':'COMMITTED:-1';
    const child=spawnSync('C:/Users/ZenBook/.codex/tmp/edx-jdk21-20260911/runtime/jdk21.0.12_9/bin/java.exe',[
      '-cp',path.join(repo,'private/build-20260924-recovery/tools')+';C:/Users/ZenBook/.codex/tmp/edx-next-build-20260911/build/libs/EssentialsDX-0.1.0-SNAPSHOT.jar',
      'com.dravorax.essentialsdx.storage.FileRecoveryFixture',root,checkpoint],{encoding:'utf8',timeout:30000});
    assert.equal(child.status,0,child.stderr||child.error?.message);
    assert.ok(child.stdout.includes('TEST PROCESS HALT at '+checkpoint));
    const ledger=db();let transaction,entries;
    try{
      transaction=ledger.prepare('SELECT id,state FROM edx_file_transaction').get();
      entries=ledger.prepare('SELECT path,previous_hash,proposed_hash FROM edx_file_entries ORDER BY position').all();
    }finally{ledger.close();}
    assert.equal(transaction.state,platform==='folia'?'PREPARED':'COMMITTED');assert.equal(entries.length,3);
    for(const entry of entries)assert.equal(entry.previous_hash,before[entry.path]);
    const interrupted=snapshot();
    entries.forEach((entry,index)=>assert.equal(interrupted[entry.path],platform==='paper'||index===0?entry.proposed_hash:entry.previous_hash));
    const result={platform,checkpoint,jar:hash(path.join(root,'../EssentialsDX-0.1.0.jar')),transaction,before,
      expected:Object.fromEntries(entries.map(e=>[e.path,platform==='folia'?e.previous_hash:e.proposed_hash])),interrupted};
    const name=`${platform}-recovery-${Date.now()}.json`;
    fs.writeFileSync(path.join(evidence,name),JSON.stringify(result,null,2)+'\n',{flag:'wx'});
    console.log(JSON.stringify({event:'PREPARED',evidence:name,...result}));
  }else{
    if(!evidenceName||path.basename(evidenceName)!==evidenceName)throw Error('Use the prepare output evidence filename');
    const saved=JSON.parse(fs.readFileSync(path.join(evidence,evidenceName),'utf8'));
    assert.equal(saved.platform,platform);assert.equal(saved.jar,hash(path.join(root,'../EssentialsDX-0.1.0.jar')));
    assert.deepEqual(snapshot(),saved.expected,'Startup must recover every file byte-for-byte');
    const ledger=db();try{
      assert.equal(ledger.prepare('PRAGMA integrity_check').get().integrity_check,'ok');
      assert.equal(ledger.prepare('SELECT COUNT(*) count FROM edx_file_transaction').get().count,0);
      assert.equal(ledger.prepare('SELECT COUNT(*) count FROM edx_file_entries').get().count,0);
    }finally{ledger.close();}
    const outcome=platform==='folia'?'ROLLED_BACK':'COMPLETED';
    const log=fs.readFileSync(path.join(base,platform,'logs/latest.log'),'utf8');
    assert.ok(log.includes(`Recovered file transaction ${saved.transaction.id}: ${outcome} (3 files)`));
    assert.ok(/Done \(/.test(log),'Server startup must finish');
    const result={event:'PASS',platform,outcome,transaction:saved.transaction.id,jar:saved.jar,files:snapshot(),pending:0,entries:0,integrity:'ok'};
    fs.writeFileSync(path.join(evidence,evidenceName.replace('.json','-verified.json')),JSON.stringify(result,null,2)+'\n',{flag:'wx'});
    console.log(JSON.stringify(result));
  }
})().catch(error=>{console.error(error);process.exitCode=1;});
