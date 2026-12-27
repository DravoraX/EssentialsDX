// Fixed disposable loopback fixtures only. Windows file-replacement failure and
// process interruption after acknowledged metadata commits. Never production.
const fs=require('node:fs'),path=require('node:path'),net=require('node:net'),assert=require('node:assert/strict'),crypto=require('node:crypto');
const {spawn}=require('node:child_process');
const [stage,platform,run]=process.argv.slice(2),ports={paper:25579,folia:25580,spigot:25583,purpur:25584};
assert(['prepare','arm','checkpoint','verify','finish'].includes(stage)&&ports[platform]&&/^[a-z0-9-]{1,20}$/.test(run||''),'Use prepare|arm|checkpoint|verify|finish platform unique-run');
const root=path.join('C:/Users/ZenBook/.codex/tmp/edx-native-20260915',platform),owner='80a81c62-b964-31eb-815b-a016c58cb9b2';
const folder=path.resolve(__dirname,'../../private/acceptance-20261015-file-durability/native');fs.mkdirSync(folder,{recursive:true});
const prefix=`${platform}-${run}`,manifestFile=path.join(folder,prefix+'-manifest.json'),proofFile=path.join(folder,prefix+'-proof.json');
const locations=path.join(root,'plugins/EssentialsDX/data/locations.yml'),profiles=path.join(root,'plugins/EssentialsDX/data/profiles.yml');
const artifact=path.join(root,'plugins/EssentialsDX-0.2.13.jar'),expected='9d44fd527bf49da321db62dfec5f91b5a656037832519dfe46badc44efc160c7';
const names={base:'edx_dur_base',saved:'edx_dur_saved',denied:'edx_dur_denied'},nicks={base:'EDXBefore',saved:'EDXCommitted',denied:'EDXRejected'};
const deps=process.env.EDX_CLIENT_DEPENDENCIES;assert(deps,'Set EDX_CLIENT_DEPENDENCIES');
const mc=require(path.join(deps,'minecraft-protocol')),nbt=require(path.join(deps,'prismarine-nbt'));
const log=fs.createWriteStream(path.join(folder,`${prefix}-${stage}-${Date.now()}.jsonl`),{flags:'wx'});
const emit=(event,value)=>{const line=JSON.stringify({at:Date.now(),event,value});log.write(line+'\n');console.log(line);};
const delay=ms=>new Promise(resolve=>setTimeout(resolve,ms)),sha=file=>crypto.createHash('sha256').update(fs.readFileSync(file)).digest('hex');
function section(file,key,indent){const lines=fs.readFileSync(file,'utf8').split(/\r?\n/),head=' '.repeat(indent)+key+':';
  const start=lines.indexOf(head);if(start<0)return null;let end=start+1;
  while(end<lines.length&&(!lines[end].trim()||lines[end].startsWith(' '.repeat(indent+1))))end++;
  return lines.slice(start+1,end).join('\n');}
function scalar(body,key,indent){const value=body?.match(new RegExp('^'+' '.repeat(indent)+key+': (.*)$','m'))?.[1];
  if(value===undefined)return null;if(/^\d+$/.test(value))return Number(value);return value.replace(/^'(.*)'$/,'$1').replace(/^"(.*)"$/,'$1');}
function profile(){const body=section(profiles,owner,2);assert(body,'Known fixture profile required');return {
  nickname:scalar(body,'nickname',4),firstJoin:scalar(body,'first-join',4),lastSeen:scalar(body,'last-seen',4),playtime:scalar(body,'playtime-millis',4)};}
function home(name){const own=section(locations,owner,2);if(!own)return null;const lines=own.split('\n'),start=lines.indexOf('    '+name+':');if(start<0)return null;
  let end=start+1;while(end<lines.length&&lines[end].startsWith('      '))end++;
  return lines.slice(start+1,end).join('\n');}
async function stopped(){await new Promise((resolve,reject)=>{const s=net.connect({host:'127.0.0.1',port:ports[platform]});s.setTimeout(3000);
  s.once('connect',()=>{s.destroy();reject(Error('Stop fixture first'));});s.once('timeout',()=>{s.destroy();reject(Error('Cannot verify stopped fixture'));});
  s.once('error',e=>e.code==='ECONNREFUSED'?resolve():reject(e));});}
const abc='abcdefghijklmnopqrstuvwxyz',caps='ᴀʙᴄᴅᴇꜰɢʜɪᴊᴋʟᴍɴᴏᴘǫʀsᴛᴜᴠᴡxʏᴢ';
const plain=x=>typeof x==='string'?x:Array.isArray(x)?x.map(plain).join(''):x&&typeof x==='object'?(x.text||x['']||x.translate||'')+plain(x.extra||[]):'';
const fold=x=>plain(x).toLowerCase().replace(/[ᴀʙᴄᴅᴇꜰғɢʜɪᴊᴋʟᴍɴᴏᴘǫʀᴛᴜᴠᴡʏᴢ]/g,c=>c==='ғ'?'f':abc[caps.indexOf(c)]);
const clients=[];let locker;
function connect(){const c=mc.createClient({host:'127.0.0.1',port:ports[platform],username:'DXAudit',auth:'offline',version:'1.21.11',clientSettings:{viewDistance:2}});
  const s={c,ready:false,health:null,loading:true,ended:false,messages:[],items:[],window:null,sequence:0,state:0,position:null};clients.push(s);
  c.on('respawn',()=>s.loading=true);c.on('position',p=>{c.write('teleport_confirm',{teleportId:p.teleportId});if(s.loading){c.write('player_loaded',{});s.loading=false;}s.ready=true;s.position=p;});
  c.on('update_health',p=>{s.health=p.health;if(p.health<=0)c.write('client_command',{payload:0});});
  c.on('chunk_batch_finished',()=>c.write('chunk_batch_received',{chunksPerTick:8}));
  c.on('open_window',p=>{s.window=p.windowId;s.sequence++;s.items=[];emit('OPEN',fold(nbt.simplify(p.windowTitle)));});
  c.on('close_window',()=>s.window=null);c.on('window_items',p=>{if(p.windowId===s.window){s.items=p.items;s.state=p.stateId;}});
  c.on('set_slot',p=>{if(p.windowId===s.window){s.items[p.slot]=p.item;s.state=p.stateId;}});
  c.on('system_chat',p=>{const text=fold(nbt.simplify(p.content));s.messages.push(text);emit('CHAT',text);});
  c.on('end',reason=>{s.ended=true;emit('END',reason);});c.on('error',e=>emit('CLIENT_ERROR',e.message));return s;}
async function wait(test,label,timeout=30000){const at=Date.now();while(!await test()){if(Date.now()-at>timeout)throw Error('Timeout: '+label);await delay(25);}}
async function login(){const s=connect();await wait(()=>s.ready&&s.health>0&&!s.ended,'living login');await delay(1700);return s;}
async function command(s,text,predicate){const from=s.messages.length;emit('COMMAND',text);s.c.chat(text);await wait(()=>{
  if(s.ended)throw Error('Disconnected during '+text);return s.messages.slice(from).some(predicate);},text);await delay(150);}
async function close(s){if(s.window!==null){s.c.write('close_window',{windowId:s.window});s.window=null;await delay(150);}}
async function rename(s,predicate){await close(s);const seq=s.sequence;s.c.chat(`/home rename ${names.base} ${names.saved}`);
  await wait(()=>s.sequence>seq&&s.items.length>=27,'rename review');const from=s.messages.length;
  for(let i=0;i<5;i++)s.c.write('window_click',{windowId:s.window,stateId:s.state,slot:15,mouseButton:0,mode:0,changedSlots:[],cursorItem:null});
  await wait(()=>s.messages.slice(from).some(predicate),'rename acknowledgement');await delay(250);return s.messages.slice(from);}
async function lock(){const executable=process.env.EDX_POWERSHELL;assert(executable&&fs.existsSync(executable),'Set EDX_POWERSHELL');
  const child=spawn(executable,['-NoLogo','-NoProfile','-NonInteractive','-File',path.join(__dirname,'hold-disposable-data-files.ps1'),'-Platform',platform],{windowsHide:true,stdio:['pipe','pipe','pipe']});
  const state={child,out:'',error:'',ended:false,code:null};locker=state;
  child.stdout.on('data',b=>{state.out+=b;emit('FILE_LOCK_OUTPUT',String(b).trim());});child.stderr.on('data',b=>{state.error+=b;emit('FILE_LOCK_ERROR',String(b));});
  child.on('exit',code=>{state.ended=true;state.code=code;});child.on('error',e=>{state.ended=true;state.error+=e.message;});
  await wait(()=>{if(state.ended)throw Error('File lock helper exited: '+state.error);return state.out.includes('FILE_REPLACEMENT_LOCKED');},'native file replacement lock');}
async function unlock(){if(!locker)return;const state=locker;if(!state.ended)state.child.stdin.end('release\n');
  await wait(()=>state.ended,'lock helper exit');assert.equal(state.code,0,state.error);assert(state.out.includes('FILE_REPLACEMENT_RELEASED'));locker=null;}
(async()=>{
  assert.equal(sha(artifact),expected);assert.match(fs.readFileSync(path.join(root,'server.properties'),'utf8'),/^server-ip=127\.0\.0\.1\s*$/m);
  if(stage==='prepare'){
    await stopped();assert(!fs.existsSync(manifestFile),'Preserve previous evidence');for(const name of Object.values(names))assert.equal(home(name),null);
    const before=profile();assert.equal(before.nickname,null,'Do not overwrite an existing fixture nickname');
    fs.writeFileSync(manifestFile,JSON.stringify({platform,run,artifactSha256:expected,before,preparedAt:Date.now()}),{flag:'wx'});emit('PREPARED',{platform,run,before});return;
  }
  const manifest=JSON.parse(fs.readFileSync(manifestFile,'utf8'));assert.equal(manifest.artifactSha256,expected);
  if(stage==='checkpoint'||stage==='finish'){
    await stopped();const proof=JSON.parse(fs.readFileSync(proofFile,'utf8')),saved=profile();assert.equal(saved.firstJoin,manifest.before.firstJoin);
    assert(saved.playtime>=proof.profile.playtime,'Durable playtime regressed');assert.equal(home(names.denied),null);assert.equal(home(names.base),null);
    if(stage==='checkpoint'){assert.equal(home(names.saved),proof.savedHome);assert.equal(saved.nickname,nicks.saved);}
    else {assert.equal(home(names.saved),null);assert.equal(saved.nickname,manifest.before.nickname);}
    emit(stage==='checkpoint'?'CHECKPOINT_PASS':'FINISH_PASS',{platform,run,profile:saved,homePreserved:stage==='checkpoint',noRejectedChanges:true});return;
  }
  let s=await login();
  if(stage==='verify'){
    const proof=JSON.parse(fs.readFileSync(proofFile,'utf8'));
    for(let attempt=0;attempt<2;attempt++){
      assert.equal(home(names.saved),proof.savedHome);assert.equal(profile().nickname,nicks.saved);assert.equal(profile().firstJoin,manifest.before.firstJoin);
      await command(s,'/realname '+nicks.saved,t=>t.includes('dxaudit')&&!t.includes('no online player'));
      const seq=s.sequence;s.c.chat('/homes');await wait(()=>s.sequence>seq&&s.items.length>=36,'saved home dashboard');
      assert(s.items.some(item=>JSON.stringify(item||{}).includes(names.saved)),'Persisted home missing from live cache');
      assert(!s.items.some(item=>JSON.stringify(item||{}).includes(names.denied)),'Rejected home leaked into live cache');await close(s);
      if(attempt===0){const pos=s.position;await command(s,'/home '+names.saved,t=>t.includes('teleport complete'));
        assert(Math.hypot(s.position.x-pos.x,s.position.y-pos.y,s.position.z-pos.z)<6,'Unexpected recovered home destination');
        s.c.end('first persistence login');await wait(()=>s.ended,'logout');await delay(1000);s=await login();}
    }
    await command(s,'/delhome '+names.saved,t=>t.includes(names.saved)&&t.includes('deleted'));assert.equal(home(names.saved),null);
    await command(s,'/nick off',t=>t.includes('reset the nickname'));assert.equal(profile().nickname,null);
    emit('PASS',{platform,run,checks:['two-recovery-logins','live-home-cache','native-home-teleport','saved-nickname-applied','no-rejected-state-replay','cleanup-committed']});return;
  }
  assert(!fs.existsSync(proofFile),'Preserve prior proof');for(const name of Object.values(names))assert.equal(home(name),null);
  await command(s,'/sethome '+names.base,t=>t.includes(names.base)&&t.includes('saved'));const baselineHome=home(names.base);assert(baselineHome);
  await command(s,'/nick '+nicks.base,t=>t.includes("nickname is now")&&t.includes(nicks.base.toLowerCase()));assert.equal(profile().nickname,nicks.base);
  const homeHash=sha(locations);await lock();const lockedAt=Date.now();
  await command(s,'/sethome '+names.denied,t=>t.includes('save not confirmed'));assert.equal(sha(locations),homeHash);
  await command(s,'/home '+names.denied,t=>t.includes('does not exist'));
  const failed=await rename(s,t=>t.includes('save not confirmed'));assert(!failed.some(t=>t.includes('home renamed')));
  assert.equal(home(names.base),baselineHome);assert.equal(home(names.saved),null);await close(s);
  await command(s,'/nick '+nicks.denied,t=>t.includes('nickname save was not confirmed'));assert.equal(profile().nickname,nicks.base);
  await command(s,'/realname '+nicks.base,t=>t.includes('dxaudit')&&!t.includes('no online player'));
  await command(s,'/realname '+nicks.denied,t=>t.includes('no online player'));assert(Date.now()-lockedAt<15000,'Do not pass by helper timeout');
  await unlock();emit('FAILED_WRITES_NOT_PUBLISHED',{platform,homeHashUnchanged:true,originalNicknameApplied:true});
  const renamed=await rename(s,t=>t.includes('home renamed to '+names.saved));assert.equal(renamed.filter(t=>t.includes('home renamed to '+names.saved)).length,1);
  assert.equal(home(names.base),null);assert.equal(home(names.saved),baselineHome);await close(s);
  await command(s,'/nick '+nicks.saved,t=>t.includes('nickname is now')&&t.includes(nicks.saved.toLowerCase()));assert.equal(profile().nickname,nicks.saved);
  const proof={platform,run,artifactSha256:expected,profile:profile(),savedHome:home(names.saved),locationsSha256:sha(locations),at:Date.now(),failedWritesRejected:true};
  fs.writeFileSync(proofFile,JSON.stringify(proof),{flag:'wx'});emit('CRASH_READY',proof);
  await wait(()=>s.ended,'verified disposable process interruption',120000);emit('ARM_PASS',{platform,run});
})().catch(error=>{emit('FAIL',{message:error.message,stack:error.stack});process.exitCode=1;}).finally(async()=>{
  try{await unlock();}catch(e){emit('LOCK_REVIEW_REQUIRED',e.message);process.exitCode=1;}
  for(const s of clients)if(!s.ended)s.c.end('file durability acceptance complete');await delay(250);log.end();
});
