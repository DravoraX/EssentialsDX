// Disposable loopback fixtures only. Creates retained synthetic cases/audits;
// it does not delete records, issue punishments or grant permissions.
const path=require('node:path'),fs=require('node:fs'),assert=require('node:assert/strict');
const {DatabaseSync}=require('node:sqlite');
const deps=process.env.EDX_CLIENT_DEPENDENCIES;if(!deps)throw Error('Set EDX_CLIENT_DEPENDENCIES');
const mc=require(path.join(deps,'minecraft-protocol')),nbt=require(path.join(deps,'prismarine-nbt'));
const port=Number(process.argv[2]),fixtures={25579:'paper',25580:'folia'};if(!fixtures[port])throw Error('Disposable ports only');
const database=path.join('C:/Users/ZenBook/.codex/tmp/edx-native-20260915',fixtures[port],'plugins/EssentialsDX/data/moderation.yml.sqlite');
const directory=path.resolve(__dirname,'../../private/build-20261005-cases/native');fs.mkdirSync(directory,{recursive:true});
const run='edx_case_desk_'+Date.now(),logPath=path.join(directory,`${fixtures[port]}-${run}.jsonl`),log=fs.createWriteStream(logPath);
const emit=(event,payload)=>{const line=JSON.stringify({at:Date.now(),event,payload},(_,v)=>typeof v==='bigint'?v.toString():v);console.log(line);log.write(line+'\n');};
const delay=ms=>new Promise(r=>setTimeout(r,ms));
const plain=x=>typeof x==='string'?x:Array.isArray(x)?x.map(plain).join(''):x&&typeof x==='object'?(x.text||x['']||x.translate||'')+plain(x.with||[])+plain(x.extra||[]):'';
const caps='ᴀʙᴄᴅᴇꜰɢʜɪᴊᴋʟᴍɴᴏᴘǫʀꜱᴛᴜᴠᴡxʏᴢ',abc='abcdefghijklmnopqrstuvwxyz';
const fold=t=>t.toLowerCase().replace(/[ᴀʙᴄᴅᴇꜰɢʜɪᴊᴋʟᴍɴᴏᴘǫʀꜱᴛᴜᴠᴡʏᴢ]/g,c=>abc[caps.indexOf(c)]).replace(/ғ/g,'f');
const clean=x=>{try{return nbt.simplify(x);}catch{return x;}};
const denied=t=>t.includes('permission')||t.includes('unknown')||t.includes('commands.generic.unknown');
function bot(username){
 const c=mc.createClient({host:'127.0.0.1',port,username,auth:'offline',version:'1.21.11',clientSettings:{viewDistance:2}});
 const b={c,ready:false,ended:false,messages:[],opens:0,items:[],window:null,state:0,title:''};
 c.on('position',p=>{c.write('teleport_confirm',{teleportId:p.teleportId});if(!b.ready)c.write('player_loaded',{});b.ready=true;});
 c.on('chunk_batch_finished',()=>c.write('chunk_batch_received',{chunksPerTick:8}));
 c.on('system_chat',p=>{const text=fold(plain(clean(p.content)));b.messages.push(text);emit('CHAT',{username,text});});
 c.on('open_window',p=>{b.window=p.windowId;b.opens++;b.items=[];b.title=fold(plain(clean(p.windowTitle)));emit('OPEN',{username,title:b.title});});
 c.on('window_items',p=>{if(p.windowId===b.window){b.items=p.items;b.state=p.stateId;}});
 c.on('set_slot',p=>{if(p.windowId===b.window){b.items[p.slot]=p.item;b.state=p.stateId;}});
 c.on('close_window',()=>{b.window=null;b.items=[];});
 c.on('error',e=>emit('ERROR',{username,message:e.message}));c.on('end',e=>{b.ended=true;emit('END',{username,reason:e});});return b;
}
const staff=bot('DXAudit');let second,ordinary,id;
async function wait(test,label){const start=Date.now();while(!test()){if(staff.ended||Date.now()-start>30000)throw Error('Timeout '+label);await delay(30);}}
async function command(b,text,match){const start=b.messages.length;emit('COMMAND',{username:b.c.username,text});b.c.chat(text);await wait(()=>b.messages.slice(start).some(match),text);await delay(350);return b.messages.slice(start).find(match);}
function sql(callback){const db=new DatabaseSync(database,{readOnly:true});try{return callback(db);}finally{db.close();}}
function current(){return sql(db=>db.prepare('SELECT payload FROM edx_cases WHERE id=?').get(id)?.payload);}
function revision(){return Number(current().match(/^revision: (\d+)$/m)[1]);}
function events(){return sql(db=>db.prepare('SELECT sequence,action,actor_name,detail FROM edx_case_events WHERE id=? ORDER BY sequence DESC').all(id));}
function itemText(slot){return fold(JSON.stringify(staff.items[slot]||{},(_,v)=>typeof v==='bigint'?v.toString():v));}
async function open(text,title){const before=staff.opens;staff.c.chat(text);await wait(()=>staff.opens>before&&staff.title.includes(title)&&staff.items.length>=54,text);assert.ok(!staff.title.includes('<gradient'),'Title contains unresolved markup');await delay(250);}
async function click(slot,title,repeat=1){const before=staff.opens;for(let i=0;i<repeat;i++)staff.c.write('window_click',{windowId:staff.window,stateId:staff.state,slot,mouseButton:0,mode:0,changedSlots:[],cursorItem:null});
 if(title){await wait(()=>staff.opens>before&&staff.title.includes(title)&&staff.items.length>=54,'click '+slot+' -> '+title);assert.ok(!staff.title.includes('<gradient'),'Title contains unresolved markup');}else await delay(450);}
async function inspect(){await open('/cases gui 1 all','case desk');const slot=staff.items.findIndex((_,i)=>itemText(i).includes(id.slice(0,8)));assert.ok(slot>=0,'Retained case card is discoverable');await click(slot,'case #');assert.ok(itemText(10).includes(id));}
async function input(slot,text){await click(slot,null);const before=staff.opens;staff.c.chat(text);await wait(()=>staff.opens>before&&staff.title.includes('review case change')&&staff.items.length>=54,'private review');assert.ok(!staff.title.includes('<gradient'),'Review contains unresolved markup');await delay(200);}
async function confirm(expected){const before=staff.messages.length;await click(51,null,8);await wait(()=>staff.messages.slice(before).some(t=>t.includes('case change saved and audited')),'durable change acknowledgment');await wait(()=>staff.title.includes('case #')&&staff.items.length>=54,'refreshed detail');assert.equal(revision(),expected);assert.equal(events().length,expected);}
(async()=>{
 await wait(()=>staff.ready&&staff.c.chat,'staff login');await delay(4000);second=bot('DXRegion1');await wait(()=>second.ready&&second.c.chat,'second staff');await delay(4000);ordinary=bot('DXNoPerm');await wait(()=>ordinary.ready&&ordinary.c.chat,'ordinary login');await delay(1800);
 if(process.argv[3]==='verify'){
  id=process.argv[4];assert.match(id,/^[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}$/);assert.equal(revision(),25);assert.equal(events().length,25);
  assert.match(current(),/^status: OPEN$/m);assert.ok(current().includes('https://example.invalid/'));assert.ok(current().includes('Private appeal'));
  await inspect();await click(22,'case audit');await click(53,'case audit');await click(53,'case audit');
  assert.ok(staff.items.some((_,i)=>i!==4&&itemText(i).includes('report')),'Original report retained after restart');
  await command(staff,'/edx doctor',t=>t.includes('healthy'));emit('PASS',{caseId:id,revision:25,checks:['native-restart-case-and-audit-persistence','all-audit-pages-after-restart','doctor'],logPath});return;
 }
 await command(ordinary,'/cases',denied);await command(ordinary,'/report DXRegion3 '+run,denied);
 const response=await command(staff,'/report DXRegion3 '+run,t=>t.includes('report saved'));id=response.match(/[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}/)[0];assert.equal(revision(),1);assert.equal(events().length,1);
 await open('/cases','case desk');assert.ok(staff.items.some((_,i)=>itemText(i).includes(id.slice(0,8))));
 await inspect();await click(12,'report');assert.ok(itemText(22).includes(run));await click(48,'case #');
 await click(28,'review case change');assert.equal(revision(),1,'Opening assignment review cannot save');await confirm(2);
 assert.ok(current().includes('80a81c62-b964-31eb-815b-a016c58cb9b2'),'Self-assignment captured staff UUID');
 await input(29,'Audited GUI note '+run);assert.equal(revision(),2);await confirm(3);
 const evidence='https://example.invalid/'+run+'/'+'x'.repeat(100);await input(30,evidence);assert.equal(revision(),3);await confirm(4);
 await input(32,'Private appeal '+run);assert.equal(revision(),4);
 await command(second,'/cases note '+id+' Concurrent staff '+run,t=>t.includes('case update saved'));assert.equal(revision(),5);
 const before=staff.messages.length;await click(51,null);await wait(()=>staff.messages.slice(before).some(t=>t.includes('case changed during review')),'stale review rejected');assert.equal(revision(),5);assert.equal(events().length,5);assert.ok(!current().includes('Private appeal'),'Stale appeal never overwritten');
 await inspect();await input(32,'Private appeal '+run);await confirm(6);
 await input(34,'Resolved after review '+run);assert.equal(revision(),6);await confirm(7);assert.match(current(),/^status: CLOSED$/m);
 await input(34,'Reopened for followup '+run);await confirm(8);assert.match(current(),/^status: OPEN$/m);
 // More than 20 retained audit events: the GUI must reach old events, not truncate.
 for(let i=0;i<17;i++)await command(second,'/cases note '+id+' Paged audit '+run+' '+i,t=>t.includes('case update saved'));
 assert.equal(revision(),25);await inspect();await click(22,'case audit');assert.ok(itemText(4).includes('25'));
 await click(53,'case audit');assert.ok(itemText(4).includes('2'));await click(53,'case audit');assert.ok(itemText(4).includes('3'));
 const oldest=staff.items.findIndex((_,i)=>itemText(i).includes('report')&&i!==4);assert.ok(oldest>=0,'First REPORT event present beyond latest twenty');await click(oldest,'audit #');assert.ok(itemText(22).includes(run));
 await command(staff,'/edx doctor',t=>t.includes('healthy'));await command(staff,'/edx debug',t=>t.includes('performance'));
 assert.equal(sql(db=>db.prepare('PRAGMA integrity_check').get().integrity_check),'ok');
 emit('PASS',{caseId:id,revision:revision(),checks:['ordinary-permission-denial','report-durable-before-ack','no-argument-browser','full-reader','assignment-review','rapid-confirm-exact-once','private-note-evidence-appeal','concurrent-stale-review-denial','close-reopen','full-audit-pagination','no-audit-deletion','doctor-debug'],logPath});
})().catch(e=>{emit('FAIL',{message:e.message,stack:e.stack,caseId:id});process.exitCode=1;}).finally(async()=>{for(const b of[staff,second,ordinary])if(b&&!b.ended)b.c.end('case desk checks complete');await delay(500);log.end();});
