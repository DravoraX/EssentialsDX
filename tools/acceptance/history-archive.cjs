// Disposable loopback fixtures only; EdxHistoryProbe grants temporary permissions to DXAudit.
// Retains synthetic punishment/archive audits, never deletes moderation data.
const path=require('node:path'),fs=require('node:fs'),assert=require('node:assert/strict');
const {DatabaseSync}=require('node:sqlite');
const deps=process.env.EDX_CLIENT_DEPENDENCIES;if(!deps)throw Error('Set EDX_CLIENT_DEPENDENCIES');
const mc=require(path.join(deps,'minecraft-protocol')),nbt=require(path.join(deps,'prismarine-nbt'));
const port=Number(process.argv[2]),fixtures={25579:'paper',25580:'folia'};if(!fixtures[port])throw Error('Disposable ports only');
const database=path.join('C:/Users/ZenBook/.codex/tmp/edx-native-20260915',fixtures[port],'plugins/EssentialsDX/data/moderation.yml.sqlite');
const run='edx_archive_'+Date.now(),reason='Reviewed '+run,expiryReason='edx_expiry_'+Date.now();
const logPath=path.join(__dirname,`history-archive-${port}-${Date.now()}.jsonl`),log=fs.createWriteStream(logPath);
const emit=(event,payload)=>{const line=JSON.stringify({at:Date.now(),event,payload});console.log(line);log.write(line+'\n');};
const delay=ms=>new Promise(r=>setTimeout(r,ms));
const plain=x=>typeof x==='string'?x:Array.isArray(x)?x.map(plain).join(''):x&&typeof x==='object'?(x.text||x['']||x.translate||'')+plain(x.with||[])+plain(x.extra||[]):'';
const caps='ᴀʙᴄᴅᴇꜰɢʜɪᴊᴋʟᴍɴᴏᴘǫʀꜱᴛᴜᴠᴡxʏᴢ',abc='abcdefghijklmnopqrstuvwxyz';
const fold=t=>t.toLowerCase().replace(/[ᴀʙᴄᴅᴇꜰɢʜɪᴊᴋʟᴍɴᴏᴘǫʀꜱᴛᴜᴠᴡʏᴢ]/g,c=>abc[caps.indexOf(c)]).replace(/ғ/g,'f');
const clean=x=>{try{return nbt.simplify(x);}catch{return x;}};
const denied=t=>t.includes('permission')||t.includes('unknown or incomplete command')||t.includes('unknown command')||t.includes('command.unknown.command')||t.includes('commands.generic.unknown');
function bot(username){
 const c=mc.createClient({host:'127.0.0.1',port,username,auth:'offline',version:'1.21.11',clientSettings:{viewDistance:2}});
 const b={c,ready:false,ended:false,messages:[],opens:0,items:[],window:null};
 c.on('position',p=>{c.write('teleport_confirm',{teleportId:p.teleportId});if(!b.ready)c.write('player_loaded',{});b.ready=true;});
 c.on('chunk_batch_finished',()=>c.write('chunk_batch_received',{chunksPerTick:8}));
 c.on('system_chat',p=>{const text=fold(plain(clean(p.content)));b.messages.push(text);emit('CHAT',{username,text});});
 c.on('open_window',p=>{b.window=p.windowId;b.opens++;b.items=[];emit('OPEN',plain(clean(p.windowTitle)));});
 c.on('window_items',p=>{if(p.windowId===b.window)b.items=p.items;});
 c.on('error',e=>emit('ERROR',e.message));c.on('end',e=>{b.ended=true;emit('END',{username,reason:e});});return b;
}
const staff=bot('DXAudit');let target;
async function wait(test,label){let start=Date.now();while(!test()){if(staff.ended||Date.now()-start>30000)throw Error('Timeout '+label);await delay(25);}}
async function command(text,match){let start=staff.messages.length;emit('COMMAND',text);staff.c.chat(text);await wait(()=>staff.messages.slice(start).some(match),text);await delay(350);return staff.messages.slice(start).find(match);}
async function review(){return (await command('/clearhistory DXHistTarget '+reason,t=>t.includes('confirm within 60'))).match(/confirm ([a-f0-9-]{36})/)[1];}
async function menu(all){let opens=staff.opens;staff.c.chat('/history DXHistTarget'+(all?' all':''));await wait(()=>staff.opens>opens&&staff.items.length>0,'history menu');await delay(300);return JSON.stringify(staff.items);}
function sqlCheck(){const db=new DatabaseSync(database,{readOnly:true});try{
 const rows=db.prepare('SELECT * FROM edx_history_archive WHERE reason=?').all(reason);assert.ok(rows.length>=2);
 for(const row of rows){assert.equal(row.actor_name,'DXAudit');assert.ok(row.archived_at>0);assert.ok(db.prepare('SELECT 1 FROM edx_punishments WHERE id=?').get(row.punishment_id));assert.ok(db.prepare('SELECT 1 FROM edx_punishment_audit WHERE id=?').get(row.punishment_id));}
 return rows.length;
}finally{db.close();}}
function priorArchives(){const db=new DatabaseSync(database,{readOnly:true});try{
 return db.prepare("SELECT punishment_id FROM edx_history_archive WHERE actor_name='DXAudit' AND reason LIKE 'Reviewed edx_archive_%'").all().map(row=>row.punishment_id.slice(0,8));
}finally{db.close();}}
(async()=>{
 await wait(()=>staff.ready&&staff.c.chat,'staff login');target=bot('DXHistTarget');await wait(()=>target.ready,'target login');await delay(2500);
 await command('/clearhistory DXHistTarget test',denied);
 await command('/edxhistoryprobe on',t=>t.includes('history_permissions_on'));
 const retainedIds=priorArchives();
 await command('/warn DXHistTarget '+run,t=>t.includes('applied warn'));
 const initial=await menu(false);assert.ok(initial.includes(run));
 for(const id of retainedIds)assert.ok(!initial.includes(id),'Previously archived punishment reappeared in ordinary history');
 staff.c.write('close_window',{windowId:staff.window});
 let token=await review();
 await command('/edxhistoryprobe off',t=>t.includes('history_permissions_off'));
 await command('/clearhistory DXHistTarget confirm '+token,denied);
 await command('/edxhistoryprobe on',t=>t.includes('history_permissions_on'));
 token=await review();await command('/warn DXHistTarget '+run+'_second',t=>t.includes('applied warn'));
 await command('/clearhistory DXHistTarget confirm '+token,t=>t.includes('history changed'));
 await command('/tempmute DXHistTarget 8s '+expiryReason,t=>t.includes('applied temp mute'));
 token=await review();await delay(9000);
 await command('/clearhistory DXHistTarget confirm '+token,t=>t.includes('archive saved'));
 const records=sqlCheck();
 await command('/clearhistory DXHistTarget confirm '+token,t=>t.includes('confirmation missing'));
 const ordinary=await menu(false);assert.ok(!ordinary.includes(run),'Archived warning remains in ordinary GUI');
 assert.ok(ordinary.includes(expiryReason),'An unreviewed newly expired punishment was archived');staff.c.write('close_window',{windowId:staff.window});
 const audit=await menu(true);assert.ok(audit.includes(run)&&audit.includes(reason),'Audit GUI omitted original record/archive reason');staff.c.write('close_window',{windowId:staff.window});
 await command('/edxhistoryprobe off',t=>t.includes('history_permissions_off'));
 await command('/history DXHistTarget all',denied);
 emit('PASS',{checks:['OP-default-denial','temporary-explicit-grants','permission-loss-denial','stale-history-denial','exact-reviewed-ids-across-expiry','durable-archive-before-ack','replay-denial','ordinary-GUI-hidden','audit-GUI-preserved','archive-view-permission'],archivedRecords:records,priorArchivesStillHidden:retainedIds.length,logPath});
})().catch(e=>{emit('FAIL',{message:e.message,stack:e.stack});process.exitCode=1;}).finally(async()=>{if(!staff.ended)staff.c.end('archive checks complete');if(target&&!target.ended)target.c.end('archive checks complete');await delay(500);log.end();});
