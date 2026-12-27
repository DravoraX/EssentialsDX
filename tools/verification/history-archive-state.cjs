// Read-only post-stop consistency check, restricted to the disposable native fixtures.
const path=require('node:path'),net=require('node:net'),assert=require('node:assert/strict');
const {DatabaseSync}=require('node:sqlite');
const platform=process.argv[2],ports={paper:25579,folia:25580};if(!ports[platform])throw Error('Choose disposable paper or folia');
(async()=>{
 await new Promise((resolve,reject)=>{
  const socket=net.connect({host:'127.0.0.1',port:ports[platform]});socket.setTimeout(3000);
  socket.once('connect',()=>{socket.destroy();reject(Error('Stop fixture first'));});
  socket.once('timeout',()=>{socket.destroy();reject(Error('Unable to verify stopped fixture'));});
  socket.once('error',e=>e.code==='ECONNREFUSED'?resolve():reject(e));
 });
 const db=new DatabaseSync(path.join('C:/Users/ZenBook/.codex/tmp/edx-native-20260915',platform,'plugins/EssentialsDX/data/moderation.yml.sqlite'),{readOnly:true});
 try{
  assert.equal(db.prepare('PRAGMA integrity_check').get().integrity_check,'ok');
  const counts=db.prepare('SELECT COUNT(*) records,COUNT(DISTINCT operation_id) operations FROM edx_history_archive').get();assert.ok(counts.records>=2);
  const missing=db.prepare('SELECT COUNT(*) n FROM edx_history_archive h WHERE NOT EXISTS (SELECT 1 FROM edx_punishments p WHERE p.id=h.punishment_id) OR NOT EXISTS (SELECT 1 FROM edx_punishment_audit a WHERE a.id=h.punishment_id)').get();assert.equal(missing.n,0);
  assert.equal(db.prepare("SELECT COUNT(*) n FROM sqlite_master WHERE type='trigger' AND name IN ('edx_history_no_update','edx_history_no_delete')").get().n,2);
  console.log(JSON.stringify({event:'PASS',platform,integrity:'ok',archivedRecords:counts.records,archiveOperations:counts.operations,missingOriginalOrAudit:0}));
 }finally{db.close();}
})().catch(e=>{console.error(e);process.exitCode=1;});
