// Disposable 1.21.11 loopback fixtures ONLY. Existing OP accounts; no OP grants,
// inventory changes, third-party command dispatch or permission mutations.
const fs=require('node:fs'),path=require('node:path'),assert=require('node:assert/strict'),crypto=require('node:crypto');
const [platform]=process.argv.slice(2),ports={paper:25579,folia:25580,spigot:25583,purpur:25584};assert(ports[platform]);
const deps=process.env.EDX_CLIENT_DEPENDENCIES;assert(deps,'Set EDX_CLIENT_DEPENDENCIES');
const mc=require(path.join(deps,'minecraft-protocol')),nbt=require(path.join(deps,'prismarine-nbt'));
const root=path.join('C:/Users/ZenBook/.codex/tmp/edx-native-20260915',platform),targetId='350f43d8-fbab-30ea-bc53-56ce4e1a1338';
const folder=path.resolve(__dirname,'../../private/acceptance-20261015-staff-actions/native');fs.mkdirSync(folder,{recursive:true});
const log=fs.createWriteStream(path.join(folder,`${platform}-staff-actions-${Date.now()}.jsonl`),{flags:'wx'});
const emit=(event,value)=>{const line=JSON.stringify({at:Date.now(),event,value});log.write(line+'\n');console.log(line);};
const delay=ms=>new Promise(resolve=>setTimeout(resolve,ms)),clients=[];
const abc='abcdefghijklmnopqrstuvwxyz',caps='ᴀʙᴄᴅᴇꜰɢʜɪᴊᴋʟᴍɴᴏᴘǫʀsᴛᴜᴠᴡxʏᴢ';
const plain=x=>typeof x==='string'?x:Array.isArray(x)?x.map(plain).join(''):x&&typeof x==='object'?(x.text||x['']||x.translate||'')+plain(x.extra||[]):'';
const fold=x=>plain(x).toLowerCase().replace(/[ᴀʙᴄᴅᴇꜰғɢʜɪᴊᴋʟᴍɴᴏᴘǫʀᴛᴜᴠᴡʏᴢ]/g,c=>c==='ғ'?'f':abc[caps.indexOf(c)]);
async function wait(test,label,timeout=30000){const start=Date.now();while(!await test()){if(Date.now()-start>timeout)throw Error('Timeout: '+label);await delay(25);}}
async function login(name){const c=mc.createClient({host:'127.0.0.1',port:ports[platform],username:name,auth:'offline',version:'1.21.11',clientSettings:{viewDistance:2}});
  const s={c,name,ready:false,loading:true,ended:false,health:null,entityId:null,glow:null,messages:[]};clients.push(s);
  c.on('login',p=>s.entityId=p.entityId);c.on('respawn',()=>s.loading=true);
  c.on('position',p=>{c.write('teleport_confirm',{teleportId:p.teleportId});if(s.loading){c.write('player_loaded',{});s.loading=false;}s.ready=true;});
  c.on('update_health',p=>{s.health=p.health;if(p.health<=0)c.write('client_command',{payload:0});});
  c.on('chunk_batch_finished',()=>c.write('chunk_batch_received',{chunksPerTick:8}));
  c.on('entity_metadata',p=>{if(p.entityId===s.entityId)for(const entry of p.metadata)if(entry.key===0){s.glow=(entry.value&64)!==0;emit('GLOW_METADATA',{name,glow:s.glow});}});
  c.on('system_chat',p=>{const text=fold(nbt.simplify(p.content));s.messages.push(text);emit('CHAT',{name,text});});
  c.on('end',reason=>{s.ended=true;emit('END',{name,reason});});c.on('error',e=>emit('CLIENT_ERROR',{name,message:e.message}));
  await wait(()=>{if(s.ended)throw Error(name+' disconnected');return s.ready&&s.health>0;},name+' living login');await delay(1200);return s;}
async function command(s,text,test){const from=s.messages.length;emit('COMMAND',{name:s.name,text});s.c.chat(text);
  await wait(()=>{if(s.ended)throw Error('Disconnected during '+text);return s.messages.slice(from).some(test);},text);await delay(150);}
let actor,target,originalGlow;
(async()=>{
  assert.equal(crypto.createHash('sha256').update(fs.readFileSync(path.join(root,'plugins/EssentialsDX-0.2.14.jar'))).digest('hex'),
    'fc8eda6591127c45a43d131b3917ba64a970360c0fc87b406fa23ff3e86cf2cc');
  assert.match(fs.readFileSync(path.join(root,'server.properties'),'utf8'),/^server-ip=127\.0\.0\.1\s*$/m);
  const ops=JSON.parse(fs.readFileSync(path.join(root,'ops.json'),'utf8'));for(const name of ['DXAudit','DXRegion2'])assert(ops.some(p=>p.name===name));
  const saved=nbt.simplify((await nbt.parse(fs.readFileSync(path.join(root,'world/playerdata',targetId+'.dat')))).parsed);
  originalGlow=Boolean(saved.Glowing);actor=await login('DXAudit');target=await login('DXRegion2');
  await command(actor,'/glow DXRegion2',t=>t.includes(originalGlow?'glow disabled':'glow enabled'));
  await wait(()=>target.glow===!originalGlow,'target native glowing metadata changed');
  await command(actor,'/glow DXRegion2',t=>t.includes(originalGlow?'glow enabled':'glow disabled'));
  await wait(()=>target.glow===originalGlow,'target native glowing metadata restored');
  const from=target.messages.length;await command(actor,'/sudo DXRegion2 ping',t=>t.includes('ran')&&t.includes('ping'));
  await wait(()=>target.messages.slice(from).some(t=>t.includes('latency')),'sudo command reply delivered to target');
  const inspectFrom=actor.messages.length;await command(actor,'/inspect DXRegion2',t=>t.includes('player inspect'));
  await wait(()=>actor.messages.slice(inspectFrom).some(t=>t.includes('ping:')),'complete inspect reply');
  assert(actor.messages.slice(inspectFrom).some(t=>t.includes('uuid:')&&t.includes(targetId)));
  emit('PASS',{platform,checks:['native-glow-metadata-toggle-and-restore','target-sudo-ping-execution','actor-private-inspect-snapshot']});
})().catch(e=>{emit('FAIL',{message:e.message,stack:e.stack});process.exitCode=1;}).finally(async()=>{
  if(actor&&!actor.ended&&target&&!target.ended&&target.glow!==null&&target.glow!==originalGlow){
    try{await command(actor,'/glow DXRegion2',t=>t.includes('glow'));await wait(()=>target.glow===originalGlow,'cleanup glow');}
    catch(e){emit('CLEANUP_FAILURE',e.message);process.exitCode=1;}}
  for(const s of clients)if(!s.ended)s.c.end('staff action acceptance complete');await delay(300);log.end();
});
