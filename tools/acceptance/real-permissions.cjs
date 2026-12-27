// Fixed loopback Folia fixture ONLY. Requires real LuckPerms + private NativePermissionFixture addon.
// No OP grants, production endpoints, command wildcards or third-party player identities.
const fs=require('node:fs'),path=require('node:path'),assert=require('node:assert/strict'),crypto=require('node:crypto');
const {DatabaseSync}=require('node:sqlite');
const deps=process.env.EDX_CLIENT_DEPENDENCIES;if(!deps)throw Error('Set EDX_CLIENT_DEPENDENCIES');
const mc=require(path.join(deps,'minecraft-protocol')),nbt=require(path.join(deps,'prismarine-nbt'));
const directory=path.resolve(__dirname,'../../private/acceptance-20261015-staff-actions/native');
fs.mkdirSync(directory,{recursive:true});
const log=fs.createWriteStream(path.join(directory,`real-permissions-${Date.now()}.jsonl`),{flags:'wx'});
const emit=(event,value)=>{const line=JSON.stringify({at:Date.now(),event,value});console.log(line);log.write(line+'\n');};
const delay=ms=>new Promise(r=>setTimeout(r,ms)),clients=[];
const caps='ᴀʙᴄᴅᴇꜰɢʜɪᴊᴋʟᴍɴᴏᴘǫʀsᴛᴜᴠᴡxʏᴢ',abc='abcdefghijklmnopqrstuvwxyz';
const plain=x=>typeof x==='string'?x:Array.isArray(x)?x.map(plain).join(''):x&&typeof x==='object'?(x.text||x['']||x.translate||'')+plain(x.extra||[]):'';
const fold=x=>plain(x).toLowerCase().replace(/[ᴀʙᴄᴅᴇꜰғɢʜɪᴊᴋʟᴍɴᴏᴘǫʀᴛᴜᴠᴡʏᴢ]/g,c=>c==='ғ'?'f':abc[caps.indexOf(c)]);
function bot(name){
 const c=mc.createClient({host:'127.0.0.1',port:25580,username:name,auth:'offline',version:'1.21.11',clientSettings:{viewDistance:2}});
 const s={c,name,ready:false,ended:false,health:null,messages:[],position:null,abilities:null};clients.push(s);
 c.on('update_health',p=>{s.health=p.health;if(p.health<=0){emit('FIXTURE_RESPAWN_REQUEST',name);c.write('client_command',{payload:0});}});
 c.on('position',p=>{c.write('teleport_confirm',{teleportId:p.teleportId});if(!s.ready)c.write('player_loaded',{});s.ready=true;s.position={x:p.x,y:p.y,z:p.z};});
 c.on('respawn',()=>s.ready=false);c.on('chunk_batch_finished',()=>c.write('chunk_batch_received',{chunksPerTick:8}));
 c.on('abilities',p=>s.abilities=p);
 c.on('system_chat',p=>{let raw;try{raw=nbt.simplify(p.content);}catch{raw=p.content;}const text=fold(raw);s.messages.push(text);emit('CHAT',{name,text});});
 c.on('error',e=>emit('CLIENT_ERROR',{name,message:e.message}));c.on('end',reason=>{s.ended=true;emit('END',{name,reason});});return s;
}
async function wait(predicate,label,timeout=30000){const start=Date.now();while(!predicate()){if(Date.now()-start>timeout)throw Error('Timeout: '+label);await delay(30);}}
async function login(name){const s=bot(name);await wait(()=>{if(s.ended)throw Error(name+' disconnected');return s.ready&&s.health>0;},name+' living login');await delay(1500);return s;}
async function command(s,text,predicate){
 if(s.name==='DXNoPerm'){await delay(Math.max(0,1200-(Date.now()-(s.lastCommand||0))));s.lastCommand=Date.now();}
 const start=s.messages.length;emit('COMMAND',{name:s.name,text});s.c.chat(text);
 await wait(()=>s.messages.slice(start).some(predicate),text);return s.messages.slice(start);
}
const denied=t=>t.includes('permission')||t.includes('action not applied')||t.includes('action not completed')||t.includes('unknown');
let staff,actor,target,configured=false;
async function control(text,predicate){return command(staff,'/edxpermfixture '+text,predicate|| (t=>t.includes('fixture_permission_changed')));}
async function setup(){const start=staff.messages.length;staff.c.chat('/edxpermfixture setup');await wait(()=>staff.messages.slice(start).some(t=>t.includes('fixture_permissions_ready'))&&staff.messages.slice(start).some(t=>t.includes('fixture_target_ready')),'fixture setup');configured=true;}
async function snapshot(){const replies=await control('snapshot',t=>t.includes('fixture_state'));const text=replies.find(t=>t.includes('fixture_state'));return Object.fromEntries([...text.matchAll(/([a-z]+)=([^ ]+)/g)].map(m=>[m[1],m[2]]));}
function speedRow(){const db=new DatabaseSync('C:/Users/ZenBook/.codex/tmp/edx-native-20260915/folia/plugins/EssentialsDX/modules/utility/data/speeds.sqlite',{readOnly:true});try{return db.prepare('SELECT walk,fly FROM player_speeds WHERE player=?').get('d4764133-9715-3d8d-b788-e52457996077');}finally{db.close();}}
(async()=>{
 const fixture='C:/Users/ZenBook/.codex/tmp/edx-native-20260915/folia';
 assert.match(fs.readFileSync(path.join(fixture,'server.properties'),'utf8'),/^server-ip=127\.0\.0\.1\s*$/m);
 const artifactSha256=crypto.createHash('sha256').update(fs.readFileSync(path.join(fixture,'plugins/EssentialsDX-0.2.14.jar'))).digest('hex');
 assert.equal(artifactSha256,'fc8eda6591127c45a43d131b3917ba64a970360c0fc87b406fa23ff3e86cf2cc');
 assert(!JSON.parse(fs.readFileSync(path.join(fixture,'ops.json'),'utf8')).some(op=>op.name==='DXNoPerm'),'Actor must remain non-OP');
 emit('ARTIFACT',{version:'0.2.14-SNAPSHOT',artifactSha256});
 staff=await login('DXAudit');actor=await login('DXNoPerm');target=await login('DXRegion1');
 assert(Math.hypot(actor.position.x-target.position.x,actor.position.z-target.position.z)>=512,'Distinct distant Folia regions');
 assert.equal(speedRow(),undefined,'Target starts without persistent speed preferences');
 await command(actor,'/heal DXRegion1',denied);await setup();const baseline=await snapshot();
 assert.equal(baseline.health,'8.0');assert.equal(baseline.food,'7');assert.equal(baseline.diamonds,'3');
 emit('SEPARATE_REGIONS',{actor:actor.position,target:target.position});
 const requests={heal:'/heal DXRegion1',feed:'/feed DXRegion1',fly:'/fly DXRegion1',god:'/god DXRegion1',
  speed:'/speed 5 DXRegion1',ping:'/ping DXRegion1',gmc:'/gmc DXRegion1',gms:'/gms DXRegion1',
  gma:'/gma DXRegion1',gmsp:'/gmsp DXRegion1',walkspeed:'/walkspeed 5 DXRegion1',flyspeed:'/flyspeed 5 DXRegion1',
  clearinventory:'/clearinventory DXRegion1 confirm',glow:'/glow DXRegion1',sudo:'/sudo DXRegion1 ping',inspect:'/inspect DXRegion1'};
 for(const [label,text] of Object.entries(requests)){
  await control('grant '+label);if(label==='clearinventory')await command(actor,'/clearinventory DXRegion1',t=>t.includes('confirm'));
  await control('arm '+label,t=>t.includes('fixture_revocation_armed'));
  await command(actor,text,denied);assert.deepEqual(await snapshot(),baseline,'Denied '+label+' did not mutate target');
  assert.equal(speedRow(),undefined,'Denied '+label+' did not persist speeds');emit('REVOKE_PASS',label);
 }
 await setup();await command(actor,'/heal DXRegion1',t=>t.includes('was healed'));assert.equal((await snapshot()).health,'20.0');
 await control('deny-base heal');await command(actor,'/heal',denied);await setup();
 await control('context world_nether',t=>t.includes('fixture_context world_nether others=false'));
 await command(actor,'/heal DXRegion1',denied);assert.equal((await snapshot()).health,'8.0');
 await control('context world',t=>t.includes('fixture_context world others=true'));
 await command(actor,'/heal DXRegion1',t=>t.includes('was healed'));assert.equal((await snapshot()).health,'20.0');
 emit('CONTEXT_PASS',['world-scoped-others-grant','nether-context-denied','return-context-allowed','base-node-denied']);
 await setup();await command(actor,'/glow DXRegion1',t=>t.includes('glow enabled'));assert.equal((await snapshot()).glow,'true');
 await command(actor,'/glow DXRegion1',t=>t.includes('glow disabled'));assert.equal((await snapshot()).glow,'false');
 await command(actor,'/sudo DXRegion1 ping',t=>t.includes('ran')&&t.includes('ping'));assert.deepEqual(await snapshot(),baseline);
 await command(actor,'/inspect DXRegion1',t=>t.includes('player inspect'));assert.deepEqual(await snapshot(),baseline);
 emit('STAFF_ACTIONS_PASS',['allowed-cross-region-glow-toggle','target-owned-sudo-dispatch','private-inspect-reply-to-actor']);
 await setup();await control('lock-speed',t=>t.includes('fixture_speed_locked'));
 const start=actor.messages.length;actor.c.chat('/walkspeed 5 DXRegion1');await delay(600);
 await control('deny walkspeed');await control('unlock-speed',t=>t.includes('fixture_speed_unlocked'));
 await wait(()=>actor.messages.slice(start).some(t=>t.includes('saved')&&t.includes('not applied')),'revoke during speed I/O feedback');
 assert.equal(speedRow().walk,5);assert.equal((await snapshot()).walk,'0.2');
 emit('IO_REVOKE_PASS',{acceptedPreferenceCommitted:true,revokedRuntimeMutationApplied:false,row:speedRow()});
 await control('grant walkspeed');await command(actor,'/walkspeed reset DXRegion1',t=>t.includes('walk speed set to 2'));
 assert.equal(speedRow(),undefined);
 emit('PASS',{checks:['real-LuckPerms','non-op-no-default-access','16-revocations-before-owner-authorization',
  'cross-region-glow-sudo-inspect',
  'unchanged-remote-state-and-storage','contextual-world-others','base-denial','allowed-cross-region-heal',
  'permission-revoked-during-speed-save-prevents-runtime-change','speed-preference-cleanup'],baseline});
})().catch(e=>{emit('FAIL',{message:e.message,stack:e.stack});process.exitCode=1;}).finally(async()=>{
 if(configured&&staff&&!staff.ended){try{
  await control('unlock-speed',t=>t.includes('fixture_speed_unlocked'));
  if(target&&!target.ended){await command(staff,'/walkspeed reset DXRegion1',t=>t.includes('walk speed set to 2'));await command(staff,'/flyspeed reset DXRegion1',t=>t.includes('flight speed set to 1'));}
  if(actor&&!actor.ended)await control('context world',t=>t.includes('fixture_context world'));
  const start=staff.messages.length;staff.c.chat('/edxpermfixture restore');await wait(()=>staff.messages.slice(start).some(t=>t.includes('fixture_permissions_restored'))&&staff.messages.slice(start).some(t=>t.includes('fixture_target_restored')),'restoration');
  if(actor&&!actor.ended)await command(actor,'/heal DXRegion1',denied);
  emit('RESTORED',{speeds:speedRow()||null,actorPermissions:'original controlled nodes',target:'original inventory/health/mode'});
 }catch(e){emit('CLEANUP_FAILURE',e.message);process.exitCode=1;}}
 clients.forEach(s=>{if(!s.ended)s.c.end('real permissions acceptance complete');});await delay(300);log.end();
});
