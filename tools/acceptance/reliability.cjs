// Fixed disposable localhost fixtures ONLY. Uses existing OP/non-OP identities; never grants permissions.
const fs=require('node:fs'),path=require('node:path'),assert=require('node:assert/strict');
const {DatabaseSync}=require('node:sqlite');
const platform=process.argv[2],ports={paper:25579,folia:25580,purpur:25584};
if(!ports[platform])throw Error('Use paper|folia|purpur disposable fixture');
const deps=process.env.EDX_CLIENT_DEPENDENCIES;if(!deps)throw Error('Set EDX_CLIENT_DEPENDENCIES');
const mc=require(path.join(deps,'minecraft-protocol')),nbt=require(path.join(deps,'prismarine-nbt'));
const data=require(path.join(deps,'minecraft-data'))('1.21.11');
const root=path.join('C:/Users/ZenBook/.codex/tmp/edx-native-20260915',platform);
const evidence=path.resolve(__dirname,platform==='purpur'?'../../private/acceptance-20261009-gates/native':'../../private/build-20261009-reliability/native');fs.mkdirSync(evidence,{recursive:true});
const log=fs.createWriteStream(path.join(evidence,`${platform}-features-${Date.now()}.jsonl`),{flags:'wx'});
const emit=(event,value)=>{const line=JSON.stringify({at:Date.now(),event,value},(_,v)=>typeof v==='bigint'?v.toString():v);log.write(line+'\n');console.log(line);};
const delay=ms=>new Promise(r=>setTimeout(r,ms));
const flatten=x=>typeof x==='string'?x:Array.isArray(x)?x.map(flatten).join(''):x&&typeof x==='object'?(x.text||x['']||'')+flatten(x.extra||[])+(x.translate||''):'';
const abc='abcdefghijklmnopqrstuvwxyz',caps='ᴀʙᴄᴅᴇꜰɢʜɪᴊᴋʟᴍɴᴏᴘǫʀsᴛᴜᴠᴡxʏᴢ';
const fold=x=>flatten(x).toLowerCase().replace(/[ᴀʙᴄᴅᴇꜰғɢʜɪᴊᴋʟᴍɴᴏᴘǫʀᴛᴜᴠᴡʏᴢ]/g,c=>c==='ғ'?'f':abc[caps.indexOf(c)]);
const clients=[];
function connect(username){
 const client=mc.createClient({host:'127.0.0.1',port:ports[platform],username,auth:'offline',version:'1.21.11',clientSettings:{viewDistance:2}});
 const s={client,ready:false,ended:false,messages:[],items:[],contents:[],window:null,seq:0,state:0,kick:''};clients.push(s);
 client.on('position',p=>{client.write('teleport_confirm',{teleportId:p.teleportId});if(!s.ready){client.write('player_loaded',{});s.ready=true;}});
 client.on('chunk_batch_finished',()=>client.write('chunk_batch_received',{chunksPerTick:8}));
 client.on('open_window',p=>{s.window=p.windowId;s.seq++;s.contents=[];});
 client.on('window_items',p=>{if(p.windowId===0)s.items=p.items;if(p.windowId===s.window){s.contents=p.items;s.state=p.stateId;}});
 client.on('set_slot',p=>{if(p.windowId===0)s.items[p.slot]=p.item;if(p.windowId===s.window){s.contents[p.slot]=p.item;s.state=p.stateId;}});
 client.on('set_player_inventory',p=>{if(p.slotId>=0&&p.slotId<36)s.items[p.slotId<9?p.slotId+36:p.slotId]=p.contents;});
 client.on('system_chat',p=>{let raw;try{raw=nbt.simplify(p.content);}catch{raw=p.content;}const text=fold(raw);s.messages.push(text);emit('CHAT',{username,text});});
 const kicked=p=>{let raw;try{raw=nbt.simplify(p.reason)??p.reason;}catch{raw=p.reason;}if(typeof raw==='string')try{raw=JSON.parse(raw);}catch{}s.kick=fold(raw);emit('KICK',{username,text:s.kick});};
 client.on('kick_disconnect',kicked);client.on('disconnect',kicked);
 client.on('error',e=>emit('CLIENT_ERROR',{username,message:e.message}));client.on('end',reason=>{s.ended=true;emit('END',{username,reason});});return s;
}
async function wait(predicate,label,timeout=15000){const start=Date.now();while(!predicate()){if(Date.now()-start>timeout)throw Error('Timeout: '+label);await delay(30);}}
async function login(name){const s=connect(name);await wait(()=>s.ready,'login '+name);await delay(1300);return s;}
async function command(s,text,predicate){const from=s.messages.length;emit('COMMAND',text);s.client.chat(text);if(predicate)await wait(()=>s.messages.slice(from).some(predicate),text);else await delay(700);}
async function open(s,text){const before=s.seq;await command(s,text);await wait(()=>s.seq>before&&s.contents.length>=54,text);}
async function click(s,slot){assert.notEqual(s.window,null);s.client.write('window_click',{windowId:s.window,stateId:s.state,slot,mouseButton:0,mode:0,changedSlots:[],cursorItem:null});await delay(500);}
async function close(s){s.client.write('close_window',{windowId:s.window});s.window=null;await delay(300);}
async function clear(s){await command(s,'/clearinventory DXAudit',t=>t.includes('confirm'));await command(s,'/clearinventory DXAudit confirm',t=>t.includes('inventory cleared'));}
function profile(){return fs.readFileSync(path.join(root,'plugins/EssentialsDX/data/profiles.yml'),'utf8').split('  80a81c62-b964-31eb-815b-a016c58cb9b2:')[1]?.split(/\r?\n  [0-9a-f]/)[0]||'';}
const count=(s,name)=>s.items.reduce((n,i)=>n+(i?.itemCount&&data.items[i.itemId]?.name===name?i.itemCount:0),0);
function sql(file,action){const db=new DatabaseSync(path.join(root,'plugins/EssentialsDX',file),{readOnly:true});try{return action(db);}finally{db.close();}}
(async()=>{
 const owner=await login('DXAudit');let guest=await login('DXNoPerm');
 for(const text of ['/maintenance on denied','/banip DXAudit 1m denied action','/unbanip 00000000-0000-0000-0000-000000000000 denied action'])
  await command(guest,text,t=>t.includes('permission')||t.includes('unknown'));
 assert.equal(sql('modules/maintenance/data/access.sqlite',d=>d.prepare('SELECT active FROM access_maintenance').get().active),0);
 await command(owner,'/maintenance allow 80a81c62-b964-31eb-815b-a016c58cb9b2',t=>t.includes('saved and audited'));
 await command(owner,'/maintenance on Native reliability check',t=>t.includes('maintenance on saved'));
 guest.client.end('maintenance reconnect');await wait(()=>guest.ended,'guest quit');await delay(600);
 guest=connect('DXNoPerm');await wait(()=>guest.ended,'maintenance denied');assert(guest.kick.includes('maintenance'));
 await command(owner,'/maintenance off Native check complete',t=>t.includes('maintenance off saved'));
 guest=await login('DXNoPerm');
 const from=owner.messages.length;await command(owner,'/banip DXNoPerm 1m Native policy regression',t=>t.includes('ip ban committed'));
 const ref=owner.messages.slice(from).join(' ').match(/[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}/)[0];
 await wait(()=>guest.ended,'ban kick');guest=connect('DXNoPerm');await wait(()=>guest.ended,'IP login blocked');assert(guest.kick.includes('blocked'));
 await command(owner,`/unbanip ${ref} Native reviewed appeal`,t=>t.includes('revoked'));
 guest=await login('DXNoPerm');guest.client.end('policy verification complete');
 const access=sql('modules/maintenance/data/access.sqlite',d=>({state:d.prepare('SELECT active FROM access_maintenance').get().active,
  bans:d.prepare('SELECT revoked,digest FROM access_bans WHERE id=?').get(ref),audits:d.prepare('SELECT COUNT(*) n FROM access_audit').get().n}));
 assert.equal(access.state,0);assert.equal(access.bans.revoked,1);assert.match(access.bans.digest,/^[0-9a-f]{64}$/);assert(access.audits>=5);
 await clear(owner);
 await command(owner,'/give DXAudit diamond 4');await wait(()=>count(owner,'diamond')===4,'four diamonds');
 await open(owner,'/sell');assert.equal(owner.contents.length,90,'six-row sell chest and player inventory');
 await click(owner,81);assert.equal(owner.contents[0]?.itemCount,4,'preview selected');
 await click(owner,0);await close(owner);assert.equal(count(owner,'diamond'),4,'removing a selection keeps inventory');
 await open(owner,'/sell');await click(owner,81);const saleFrom=owner.messages.length;await close(owner);
 await wait(()=>owner.messages.slice(saleFrom).some(t=>t.includes('sold')&&t.includes('400.00')),'selected sale');
 assert.equal(count(owner,'diamond'),0);await command(owner,'/eco take DXAudit 400',t=>t.includes('completed'));
 const previousRewards=sql('modules/kits/data/kits.sqlite',d=>d.prepare("SELECT id FROM kit_command_rewards WHERE player=? AND kit='edx_reward_fixture'").all('80a81c62-b964-31eb-815b-a016c58cb9b2')).map(r=>r.id);
 await open(owner,'/kit edx_reward_fixture');await click(owner,51);
 await wait(()=>count(owner,'diamond')===1&&count(owner,'stone')===1,'kit items and console reward');
 const reward=()=>sql('modules/kits/data/kits.sqlite',d=>d.prepare("SELECT id,status,mode,sequence_no FROM kit_command_rewards WHERE player=? AND kit='edx_reward_fixture' ORDER BY sequence_no").all('80a81c62-b964-31eb-815b-a016c58cb9b2'));
 await wait(()=>reward().filter(r=>!previousRewards.includes(r.id)&&r.status==='COMPLETE').length===2,'durable kit command completion');
 const completed=reward();assert.equal(completed.length,previousRewards.length+2);assert(completed.every(r=>r.status==='COMPLETE'));
 await command(owner,'/nick ReliabilityFixture',t=>t.includes('nickname is now'));
 assert(profile().includes('nickname: ReliabilityFixture'),'acknowledged nickname is already saved');
 owner.client.end('reconnect reward replay check');await wait(()=>owner.ended,'owner quit');await delay(700);
 const again=await login('DXAudit');assert.equal(count(again,'diamond'),1);assert.equal(count(again,'stone'),1);assert.deepEqual(reward(),completed);
 assert(profile().includes('nickname: ReliabilityFixture'),'join retains nickname');
 await command(again,'/nick off',t=>t.includes('reset the nickname'));assert(!profile().includes('nickname:'),'nickname reset committed');
 await clear(again);
 emit('PASS',{platform,checks:['non-op-denials','maintenance-durable-state','maintenance-UUID-access','IP-hash-login-block','audited-revoke',
  'deselection-no-item-movement','native-sale-on-close','trusted-kit-command-order-and-completion','reconnect-no-reward-replay','nickname-save-before-ack','profile-reconnect-and-reset']});
})().catch(e=>{emit('FAIL',{message:e.message,stack:e.stack});process.exitCode=1;}).finally(async()=>{clients.forEach(s=>{if(!s.ended)s.client.end('acceptance complete');});await delay(500);log.end();});
