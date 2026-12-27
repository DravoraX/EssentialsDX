// Independent read-only verification of a completed disposable recovery-matrix run.
const fs=require('node:fs'),path=require('node:path'),assert=require('node:assert/strict'),crypto=require('node:crypto');
const {DatabaseSync}=require('node:sqlite');
const [platform,run]=process.argv.slice(2);assert(['paper','folia','spigot','purpur'].includes(platform));assert.match(run||'',/^[a-f0-9]{12}$/);
const folder=path.resolve(__dirname,`../../private/acceptance-20261015-recovery-matrix/${platform}-${run}`);
const load=name=>JSON.parse(fs.readFileSync(path.join(folder,name),'utf8'));
const manifest=load('manifest.json'),final=load('final-native-assertions.json'),proof=load('crash-proof.json'),before=load('before-state.json'),after=load('after-state.json');
const deps=process.env.EDX_CLIENT_DEPENDENCIES;assert(deps,'Set EDX_CLIENT_DEPENDENCIES');const nbt=require(path.join(deps,'prismarine-nbt'));
const canonical=x=>typeof x==='bigint'?x.toString():Array.isArray(x)?x.map(canonical):x&&typeof x==='object'?Object.fromEntries(Object.keys(x).sort().map(k=>[k,canonical(x[k])])):x;
const hash=items=>crypto.createHash('sha256').update(JSON.stringify(canonical([...items].sort((a,b)=>a.Slot-b.Slot)))).digest('hex');
async function native(c){return nbt.simplify((await nbt.parse(fs.readFileSync(path.join(folder,c.name+'.dat')))).parsed);}
function integrity(file){const db=new DatabaseSync(path.join(folder,file),{readOnly:true});try{
  assert.deepEqual(db.prepare('PRAGMA integrity_check').all().map(x=>x.integrity_check),['ok']);assert.deepEqual(db.prepare('PRAGMA foreign_key_check').all(),[]);
  assert.equal(db.prepare("SELECT COUNT(*) n FROM sqlite_master WHERE type='trigger' AND name='edx_disposable_sale_boundary'").get().n,0);
}finally{db.close();}}
(async()=>{
  assert.equal(manifest.platform,platform);assert.equal(manifest.run,run);assert.equal(final.artifactSha256,manifest.artifactSha256);
  assert.equal(manifest.artifactSha256,'fc8eda6591127c45a43d131b3917ba64a970360c0fc87b406fa23ff3e86cf2cc');
  const events=fs.readFileSync(path.join(folder,'events.jsonl'),'utf8').trim().split(/\r?\n/).map(JSON.parse);
  assert(!events.some(x=>['FAIL','CLEANUP_FAILURE'].includes(x.event)));assert.equal(events.filter(x=>x.event==='CASE_PASS').length,9);
  assert(events.some(x=>x.event==='RESTORED_SQL_BASELINE'));assert.equal(events.at(-1).event,'PASS');
  assert.deepEqual(after.audits,before.audits);assert.equal(final.unchangedStaffAudit,true);
  assert.equal(after.sales.length,before.sales.length+10);assert.equal(after.accounts.length,before.accounts.length+9);
  assert.equal(after.credits.length,before.credits.length+2);
  for(const row of before.sales)assert.deepEqual(after.sales.find(x=>x.id===row.id),row);
  for(const row of before.accounts)assert.deepEqual(after.accounts.find(x=>x.id===row.id),row);
  for(const row of before.credits)assert.deepEqual(after.credits.find(x=>x.id===row.id),row);
  integrity('before.sqlite');integrity('after.sqlite');
  const recovered=final.cases[7],disconnect=final.cases[8],control=await native(final.cases[0]);
  for(const c of final.cases){
    const saved=await native(c),receipt=saved.BukkitValues?.['essentialsdx:sale_inventory_checkpoint_v1'];
    const account=after.accounts.find(x=>x.id===c.owner);assert.equal(Number(account.balance),c.index>=7?1400:1000);
    assert.equal(saved.Inventory.length,c.index>=7?35:36);
    if(c.index<8)assert.equal(hash(saved.Inventory),c.nativeHash);
    assert.equal(receipt,c.index===8?final.disconnectSuccessfulRetry.id:c.receipt===null?undefined:c.receipt);
    if(c.index<7){assert.equal(after.sales.find(x=>x.id===c.id).state,c.state);assert(!after.credits.some(x=>x.id===c.id));}
    if(c.index===8){
      const plain=control.Inventory.find(x=>x.Slot===1);assert.equal(plain.id,'minecraft:diamond');assert.equal(plain.count,4);
      assert(!saved.Inventory.some(x=>x.Slot===1));
      assert.equal(hash([...saved.Inventory,plain]),c.nativeHash,'Retry removed only the plain four diamonds; retained exact custom metadata');
    }
  }
  const cancelled=final.disconnectCancelledSale,retry=final.disconnectSuccessfulRetry;
  assert.equal(cancelled.player_id,disconnect.owner);assert.equal(cancelled.state,'CANCELLED');assert(!after.credits.some(x=>x.id===cancelled.id));
  for(const [id,owner]of [[recovered.id,recovered.owner],[retry.id,disconnect.owner]]){
    const sale=after.sales.find(x=>x.id===id);assert.equal(sale.state,'COMPLETE');assert.equal(Number(sale.amount),400);
    const credits=after.credits.filter(x=>x.id===id);assert.equal(credits.length,1);const credit=credits[0];
    assert.equal(credit.successful,1);assert.equal(credit.source_id,owner);assert.equal(credit.target_id,owner);assert.equal(Number(credit.amount),400);
  }
  assert.equal(proof.saleId,recovered.id);assert.equal(proof.receipt,recovered.id);assert.equal(proof.state,'ITEMS_SAVED');assert.equal(proof.credits,0);assert.equal(proof.balance,1000);
  assert.equal(proof.inventorySha256,recovered.nativeHash);assert.equal(proof.inventoryCount,35);assert.equal(proof.failedRecoveryLogCount,2);
  const stopped=JSON.parse(load('force-stop-output.json').output.trim());assert.equal(stopped.event,'FORCED_DISPOSABLE_RECOVERY');
  assert.equal(stopped.pid,proof.pid);assert.equal(stopped.saleId,recovered.id);assert(stopped.at>=proof.at&&stopped.at-proof.at<=15000);
  console.log(JSON.stringify({event:'PASS',platform,run,artifactSha256:manifest.artifactSha256,nativeCases:9,
    databasesVerified:2,priorStatePreserved:true,exactRetainedMetadata:true,confirmedCredits:2,staffAuditUnchanged:true}));
})().catch(error=>{console.error(error);process.exitCode=1;});
