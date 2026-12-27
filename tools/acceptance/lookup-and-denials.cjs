// Fixed disposable 1.21.11 loopback fixtures only. Temporary grant is helper-owned, never OP.
const fs=require('node:fs'),path=require('node:path'),assert=require('node:assert/strict'),crypto=require('node:crypto');
const [mode,platform]=process.argv.slice(2),ports={paper:25579,folia:25580,spigot:25583,purpur:25584};
assert(['lookup','denials'].includes(mode)&&ports[platform],'Use lookup|denials paper|folia|spigot|purpur');
const root=path.join('C:/Users/ZenBook/.codex/tmp/edx-native-20260915',platform),folder=path.resolve(__dirname,'../../private/acceptance-20261016-command-coverage/native');
fs.mkdirSync(folder,{recursive:true});
const candidate=JSON.parse(fs.readFileSync(path.resolve(__dirname,'../../private/acceptance-20261016-command-coverage/candidate.json'),'utf8'));
assert.equal(candidate.version,'0.2.15');assert.match(candidate.sha256,/^[a-f0-9]{64}$/);
assert.equal(crypto.createHash('sha256').update(fs.readFileSync(path.join(root,'plugins/EssentialsDX-0.2.15.jar'))).digest('hex'),candidate.sha256);
const properties=fs.readFileSync(path.join(root,'server.properties'),'utf8');assert.match(properties,/^server-ip=127\.0\.0\.1\s*$/m);assert.match(properties,new RegExp(`^server-port=${ports[platform]}\\s*$`,'m'));
const ops=JSON.parse(fs.readFileSync(path.join(root,'ops.json'),'utf8'));assert(!ops.some(x=>x.name==='DXNoPerm'||x.uuid==='76045f59-19b2-36f7-a1b6-35624eb84525'));
const deps=process.env.EDX_CLIENT_DEPENDENCIES;assert(deps,'Set EDX_CLIENT_DEPENDENCIES');
const mc=require(path.join(deps,'minecraft-protocol')),nbt=require(path.join(deps,'prismarine-nbt'));
const log=fs.createWriteStream(path.join(folder,`${platform}-${mode}-${Date.now()}.jsonl`),{flags:'wx'});
const emit=(event,value)=>{const line=JSON.stringify({at:Date.now(),event,value});log.write(line+'\n');if(event!=='CHAT'&&event!=='DENIED')console.log(line);};
const abc='abcdefghijklmnopqrstuvwxyz',caps='ᴀʙᴄᴅᴇꜰɢʜɪᴊᴋʟᴍɴᴏᴘǫʀsᴛᴜᴠᴡxʏᴢ';
const plain=x=>typeof x==='string'?x:Array.isArray(x)?x.map(plain).join(''):x&&typeof x==='object'?(x.text||x['']||x.translate||'')+plain(x.extra||[]):'';
const fold=x=>plain(x).toLowerCase().replace(/[ᴀʙᴄᴅᴇꜰғɢʜɪᴊᴋʟᴍɴᴏᴘǫʀᴛᴜᴠᴡʏᴢ]/g,c=>c==='ғ'?'f':abc[caps.indexOf(c)]);
const clients=[],delay=ms=>new Promise(r=>setTimeout(r,ms));
async function wait(test,label,ms=30000){const at=Date.now();while(!await test()){if(Date.now()-at>ms)throw Error('Timeout: '+label);await delay(25);}}
async function login(name){const c=mc.createClient({host:'127.0.0.1',port:ports[platform],username:name,auth:'offline',version:'1.21.11',clientSettings:{viewDistance:2}});
  const s={c,name,ready:false,loading:true,ended:false,health:0,messages:[],opens:0,window:null};clients.push(s);
  c.on('position',p=>{c.write('teleport_confirm',{teleportId:p.teleportId});if(s.loading){c.write('player_loaded',{});s.loading=false;}s.ready=true;});
  c.on('respawn',()=>s.loading=true);c.on('update_health',p=>{s.health=p.health;if(p.health<=0)c.write('client_command',{payload:0});});
  c.on('chunk_batch_finished',()=>c.write('chunk_batch_received',{chunksPerTick:8}));
  c.on('open_window',p=>{s.opens++;s.window=p.windowId;});c.on('close_window',()=>s.window=null);
  c.on('system_chat',p=>{const text=fold(nbt.simplify(p.content));s.messages.push(text);emit('CHAT',{name,text});});
  c.on('error',e=>emit('CLIENT_ERROR',{name,message:e.message}));c.on('end',reason=>{s.ended=true;emit('END',{name,reason});});
  await wait(()=>{if(s.ended)throw Error(name+' disconnected during login');return s.ready&&s.health>0;},'living '+name+' login',60000);
  await delay(2000);if(s.window!==null){s.c.write('close_window',{windowId:s.window});s.window=null;}return s;
}
async function command(s,text,test){assert(!s.ended&&s.health>0,'Living connected fixture required');const from=s.messages.length;emit('COMMAND',{name:s.name,text});s.c.chat(text);
  await wait(()=>{if(s.ended)throw Error(s.name+' disconnected during '+text);return s.messages.slice(from).some(test);},text);await delay(100);return s.messages.slice(from);}
const denied=t=>t.includes('permission')||t.includes('unknown')||t.includes('commands.generic.unknown');
let admin,target,actor,granted=false,nickTouched=false,vanished=false,maximumTouched=false,originalMaximum=20;
const alias='EDX Emerald Knight';
async function maximum(value){maximumTouched=true;await command(target,`/minecraft:attribute @s minecraft:max_health base set ${value}`,
  t=>t.includes('commands.attribute.base_value.set.success')||t.includes('base value'));}
async function restore(){
  if(!admin||admin.ended)return;
  if(vanished&&target&&!target.ended){await command(target,'/vanish',t=>t.includes('vanish')&&t.includes('disabled'));vanished=false;}
  if(maximumTouched&&target&&!target.ended){await maximum(originalMaximum);maximumTouched=false;}
  if(nickTouched){await command(admin,'/nick DXRegion2 off',t=>t.includes('reset')&&t.includes('dxregion2'));nickTouched=false;}
  if(granted){await command(admin,'/edxlookupfixture restore',t=>t.includes('lookup_fixture_restored'));granted=false;}
}
(async()=>{
  if(mode==='denials'){
    const xml=fs.readFileSync(path.resolve(__dirname,'../../private/acceptance-20261016-command-coverage/focused-test-results/TEST-com.dravorax.essentialsdx.command.CommandInstallationCoverageTest.xml'),'utf8');
    assert.match(xml,/failures="0"/);assert.match(xml,/errors="0"/);assert.match(xml,/tests="466"/);
    const rows=[...xml.matchAll(/EDX_COMMAND_ROW\t([^\r\n<]+)/g)].map(m=>m[1].split('\t'));assert.equal(rows.length,117);
    const labels=[...new Set(rows.flatMap(r=>[r[0],...r[3].split(',').filter(Boolean)]))];assert.equal(labels.length,134);
    actor=await login('DXNoPerm');const opens=actor.opens;
    for(let i=0;i<labels.length;i++){
      const text='/essentialsdx:'+labels[i],reply=await command(actor,text,denied);assert.equal(actor.opens,opens,'Unprivileged command opened a GUI');
      assert(actor.health>0,'Living actor required throughout denial matrix');emit('DENIED',{command:text,reply});
      if((i+1)%25===0)emit('PROGRESS',{platform,completed:i+1,total:labels.length});await delay(1200);
    }
    emit('PASS',{mode,platform,artifactSha256:candidate.sha256,canonical:117,aliases:17,requests:labels.length,
      scope:'Native namespaced canonical/alias denial. Bare forms additionally covered by dispatcher-unit matrix, not this native run.'});return;
  }
  for(const name of ['DXAudit','DXRegion2'])assert(ops.some(x=>x.name===name),'Existing disposable OP required, never granted');
  const saved=nbt.simplify((await nbt.parse(fs.readFileSync(path.join(root,'world/playerdata/350f43d8-fbab-30ea-bc53-56ce4e1a1338.dat')))).parsed);
  const health=saved.attributes?.find(a=>a.id==='minecraft:max_health');originalMaximum=health?.base??20;
  assert.equal(originalMaximum,20,'Refuse unrelated custom-health fixture');assert(!health?.modifiers?.length,'Refuse unrelated health modifiers');
  admin=await login('DXAudit');target=await login('DXRegion2');actor=await login('DXNoPerm');
  await command(actor,'/realname '+alias,denied);
  granted=true;await command(admin,'/edxlookupfixture grant',t=>t.includes('lookup_fixture_granted'));
  nickTouched=true;await command(admin,'/nick DXRegion2 <green>EDX Emerald Knight</green>',t=>t.includes('nickname')&&t.includes('emerald knight'));
  await command(actor,'/realname '+alias,t=>t.includes('belongs to')&&t.includes('dxregion2'));
  await command(target,'/vanish',t=>t.includes('vanish')&&t.includes('enabled'));vanished=true;
  const hidden=await command(actor,'/realname '+alias,t=>t.includes('no online player')&&t.includes('emerald knight'));
  assert(!hidden.some(t=>t.includes('belongs to')&&t.includes('dxregion2')),'Hidden nickname disclosed an account');
  await command(admin,'/realname '+alias,t=>t.includes('belongs to')&&t.includes('dxregion2'));
  await command(target,'/vanish',t=>t.includes('vanish')&&t.includes('disabled'));vanished=false;
  await command(actor,'/realname '+alias,t=>t.includes('belongs to')&&t.includes('dxregion2'));
  await maximum(40);
  const inspection=await command(admin,'/inspect DXRegion2',t=>t.includes('health:')&&t.includes('/40'));
  assert(inspection.some(t=>t.includes('health:')&&t.includes('/40')));
  await restore();await command(actor,'/realname '+alias,denied);
  emit('PASS',{mode,platform,artifactSha256:candidate.sha256,checks:['non-op-before-and-after-denial','colored-multiword-committed-nickname',
    'hidden-account-not-disclosed','staff-bypass','visible-again-after-unvanish','native-modified-max-health-40','nickname-max-health-vanish-permission-restored']});
})().catch(error=>{emit('FAIL',{message:error.message,stack:error.stack});process.exitCode=1;}).finally(async()=>{
  try{await restore();}catch(error){emit('CLEANUP_FAILURE',error.message);process.exitCode=1;}
  for(const s of clients)if(!s.ended)s.c.end('command coverage acceptance complete');await delay(500);log.end();
});
