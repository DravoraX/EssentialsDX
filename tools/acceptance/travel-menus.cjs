// Exact fixed disposable loopback fixtures; no live accounts, OP changes or production hooks.
const fs=require('node:fs'),path=require('node:path'),assert=require('node:assert/strict'),crypto=require('node:crypto');
const platform=process.argv[2],ports={paper:25579,folia:25580,spigot:25583,purpur:25584};assert(ports[platform]);
const root=path.join('C:/Users/ZenBook/.codex/tmp/edx-native-20260915',platform),evidence=path.resolve(__dirname,'../../private/acceptance-20261016-travel-menus');
const candidate=JSON.parse(fs.readFileSync(path.join(evidence,'candidate.json'),'utf8'));assert.equal(candidate.version,'0.2.16');
assert.equal(crypto.createHash('sha256').update(fs.readFileSync(path.join(root,'plugins/EssentialsDX-0.2.16.jar'))).digest('hex'),candidate.sha256);
const ops=JSON.parse(fs.readFileSync(path.join(root,'ops.json'),'utf8'));assert(ops.some(o=>o.name==='DXAudit'));assert(!ops.some(o=>o.name==='DXNoPerm'));
const locations=path.join(root,'plugins/EssentialsDX/data/locations.yml'),probe='edx_gui_probe';
assert(!fs.readFileSync(locations,'utf8').includes(probe),'Never overwrite a preexisting warp');
const deps=process.env.EDX_CLIENT_DEPENDENCIES;assert(deps);
const mc=require(path.join(deps,'minecraft-protocol')),nbt=require(path.join(deps,'prismarine-nbt')),data=require(path.join(deps,'minecraft-data'))('1.21.11');
const caps='ᴀʙᴄᴅᴇꜰɢʜɪᴊᴋʟᴍɴᴏᴘǫʀꜱᴛᴜᴠᴡxʏᴢ',abc='abcdefghijklmnopqrstuvwxyz';
const plain=x=>typeof x==='string'?x:Array.isArray(x)?x.map(plain).join(''):x&&typeof x==='object'?(x.text||x['']||x.translate||'')+plain(x.extra||[]):'';
const fold=x=>plain(x).toLowerCase().replace(/[ᴀʙᴄᴅᴇꜰɢʜɪᴊᴋʟᴍɴᴏᴘǫʀꜱᴛᴜᴠᴡʏᴢ]/g,c=>abc[caps.indexOf(c)]).replace(/ғ/g,'f');
const emit=(event,value)=>console.log(JSON.stringify({at:Date.now(),event,value},(_,v)=>typeof v==='bigint'?String(v):v));
const delay=ms=>new Promise(r=>setTimeout(r,ms)),clients=[];
async function wait(test,label,timeout=30000){const start=Date.now();while(!test()){if(clients.some(s=>s.ended)||Date.now()-start>timeout)throw Error('Timeout/disconnect: '+label);await delay(25);}}
async function login(name){const c=mc.createClient({host:'127.0.0.1',port:ports[platform],username:name,auth:'offline',version:'1.21.11',clientSettings:{viewDistance:2}});
  const s={name,c,ready:false,loading:true,ended:false,health:0,messages:[],titles:[],opens:0,window:null,items:[],state:0,positionCount:0};clients.push(s);
  c.on('position',p=>{c.write('teleport_confirm',{teleportId:p.teleportId});if(s.loading){c.write('player_loaded',{});s.loading=false;}s.ready=true;s.positionCount++;});
  c.on('respawn',()=>s.loading=true);c.on('update_health',p=>s.health=p.health);
  c.on('chunk_batch_finished',()=>c.write('chunk_batch_received',{chunksPerTick:8}));
  c.on('system_chat',p=>{const text=fold(nbt.simplify(p.content));s.messages.push(text);emit('CHAT',{name,text});});
  c.on('set_title_text',p=>{const text=fold(nbt.simplify(p.text));s.titles.push(text);emit('TITLE',{name,text});});
  c.on('open_window',p=>{s.window=p.windowId;s.opens++;s.items=[];emit('OPEN',{name,title:fold(nbt.simplify(p.windowTitle))});});
  c.on('close_window',()=>s.window=null);
  c.on('window_items',p=>{if(p.windowId===s.window){s.items=p.items;s.state=p.stateId;}});
  c.on('set_slot',p=>{if(p.windowId===s.window){s.items[p.slot]=p.item;s.state=p.stateId;}});
  c.on('error',e=>{emit('CLIENT_ERROR',{name,message:e.message});process.exitCode=1;});c.on('end',reason=>{s.ended=true;emit('END',{name,reason});});
  await wait(()=>s.ready&&s.health>0,'living '+name+' login',60000);await delay(1500);close(s);return s;
}
function close(s){if(s.window!==null){s.c.write('close_window',{windowId:s.window});s.window=null;}}
async function command(s,text,predicate){assert(s.health>0&&!s.ended);const from=s.messages.length;emit('COMMAND',{name:s.name,text});s.c.chat(text);
  if(predicate)await wait(()=>s.messages.slice(from).some(predicate),text);await delay(1200);return s.messages.slice(from);}
async function open(s,text){close(s);const before=s.opens;await command(s,text);await wait(()=>s.opens>before&&s.items.length>0,text+' menu');}
function raw(item){return JSON.stringify(item,(_,v)=>typeof v==='bigint'?String(v):v);}
function slot(s,name){return s.items.slice(0,54).findIndex(item=>item?.itemCount>0&&raw(item).toLowerCase().includes(name.toLowerCase()));}
function click(s,which,mode=0,button=0,repeat=1){assert(s.window!==null&&which>=0);const window=s.window,state=s.state;
  for(let n=0;n<repeat;n++)s.c.write('window_click',{windowId:window,stateId:state,slot:which,mouseButton:button,mode,changedSlots:[],cursorItem:null});}
const denied=t=>t.includes('permission')||t.includes('unknown');
let admin,actor,granted=false,warpTouched=false;
async function helper(mode){await command(admin,'/edxtravelfixture '+mode,t=>t.includes('travel_fixture_'+mode));}
async function restore(){if(!admin||admin.ended)return;if(granted&&actor&&!actor.ended){close(actor);await command(actor,'/essentialsdx:tpcancel');}
  if(warpTouched){await command(admin,'/essentialsdx:delwarp '+probe,t=>t.includes('warp '+probe+' deleted'));warpTouched=false;}
  if(granted){await helper('restore');granted=false;}}
(async()=>{
  admin=await login('DXAudit');actor=await login('DXNoPerm');
  for(const cmd of ['warp','rtp','tpa'])await command(actor,'/essentialsdx:'+cmd,denied);
  granted=true;await helper('grant');warpTouched=true;
  await command(admin,'/essentialsdx:setwarp '+probe,t=>t.includes('warp '+probe+' saved'));
  await open(actor,'/essentialsdx:warps');const warpSlot=slot(actor,probe);assert(warpSlot>=0);
  const originalWindow=actor.window,originalPositions=actor.positionCount;
  for(const [mode,button]of [[1,0],[2,0],[4,0]]){click(actor,warpSlot,mode,button);await delay(250);assert.equal(actor.window,originalWindow,'Transfer gesture activated a card');}
  let titleStart=actor.titles.length;click(actor,warpSlot,0,0,5);await wait(()=>actor.titles.length>titleStart,'authorized warp countdown');
  await command(actor,'/essentialsdx:tpcancel',t=>t.includes('cancelled'));await delay(500);
  assert.equal(actor.positionCount,originalPositions,'Warmup cancellation moved the actor');emit('CHECK','native-shortcuts-ignored-and-authorized-warp-warmup-cancelled');

  await open(actor,'/essentialsdx:warps');await helper('denywarp');let from=actor.messages.length;titleStart=actor.titles.length;
  click(actor,slot(actor,probe));await wait(()=>actor.messages.slice(from).some(denied),'revoked warp selection');assert.equal(actor.titles.length,titleStart);await helper('allow');
  await open(actor,'/essentialsdx:warps');await command(admin,'/edx reload preview',t=>t.includes('/edx reload confirm'));
  await command(admin,'/edx reload confirm',t=>t.includes('reloaded'));from=actor.messages.length;titleStart=actor.titles.length;
  if(actor.window!==null){click(actor,slot(actor,probe));await wait(()=>actor.messages.slice(from).some(t=>t.includes('action not completed')),'stale menu revision');}
  assert.equal(actor.titles.length,titleStart);emit('CHECK','native-access-revocation-and-reviewed-reload-invalidate-warp');

  await open(actor,'/essentialsdx:rtp');const destination=actor.items.slice(0,54).findIndex(i=>i?.itemCount>0&&['grass_block','netherrack','end_stone'].includes(data.items[i.itemId]?.name));
  assert(destination>=0,'At least one configured destination card required');await helper('denyrtp');from=actor.messages.length;titleStart=actor.titles.length;
  click(actor,destination);await wait(()=>actor.messages.slice(from).some(denied),'revoked RTP card');assert.equal(actor.titles.length,titleStart);await helper('allow');
  emit('CHECK','native-rtp-cards-and-revoked-selection-no-search');

  await open(actor,'/essentialsdx:tpahere');let targetSlot=slot(actor,'DXAudit');assert(targetSlot>=0);
  const hereCard=fold(raw(actor.items[targetSlot]));emit('CARD',{kind:'tpahere',slot:targetSlot,text:hereCard});
  assert(hereCard.includes('to you'),'Here selector must describe bringing the target to the sender');
  let sent=actor.messages.length,received=admin.messages.length;click(actor,targetSlot,0,0,5);
  await wait(()=>actor.messages.slice(sent).some(t=>t.includes('teleport request sent')),'here request sent');await delay(700);
  assert.equal(actor.messages.slice(sent).filter(t=>t.includes('teleport request sent')).length,1,'Rapid clicks repeated a request');
  assert(admin.messages.slice(received).some(t=>t.includes('you to them')));
  await open(admin,'/essentialsdx:tpaccept');targetSlot=slot(admin,'DXNoPerm');assert(targetSlot>=0);
  const requestCard=fold(raw(admin.items[targetSlot]));emit('CARD',{kind:'pending-here',slot:targetSlot,text:requestCard});
  assert(requestCard.includes('you teleport to them'));from=admin.messages.length;click(admin,targetSlot,0,1,5);
  await wait(()=>admin.messages.slice(from).some(t=>t.includes('request denied')),'right-click denies reviewed request');
  emit('CHECK','native-tpahere-direction-and-one-exact-right-click-denial');

  await delay(1500);await open(actor,'/essentialsdx:tpa');sent=actor.messages.length;click(actor,slot(actor,'DXAudit'),0,0,5);
  await wait(()=>actor.messages.slice(sent).some(t=>t.includes('teleport request sent')),'to-target request');await delay(600);
  assert.equal(actor.messages.slice(sent).filter(t=>t.includes('teleport request sent')).length,1);
  await open(admin,'/essentialsdx:tpaccept');titleStart=actor.titles.length;from=admin.messages.length;click(admin,slot(admin,'DXNoPerm'),0,0,5);
  await wait(()=>admin.messages.slice(from).some(t=>t.includes('request accepted'))&&actor.titles.length>titleStart,'left-click reviewed acceptance');
  await command(actor,'/essentialsdx:tpcancel',t=>t.includes('cancelled'));assert.equal(actor.positionCount,originalPositions);
  emit('CHECK','native-tpa-one-request-and-one-reviewed-acceptance-warmup-cancelled');
  await restore();for(const cmd of ['warp','rtp','tpa'])await command(actor,'/essentialsdx:'+cmd,denied);
  assert(!fs.readFileSync(locations,'utf8').includes(probe));
  emit('PASS',{platform,artifactSha256:candidate.sha256,nonOpActor:true,temporaryGrantRemoved:true,probeWarpRemoved:true,
    scope:'Menu packets, gates, direction, reviewed TPA identity handoff and cancelled warmups; not new RTP terrain/teleport-completion or client-rendered visual acceptance'});
})().catch(error=>{emit('FAIL',{message:error.message,stack:error.stack});process.exitCode=1;}).finally(async()=>{
  try{await restore();}catch(error){emit('CLEANUP_FAILURE',error.message);process.exitCode=1;}
  for(const s of clients)if(!s.ended)s.c.end('travel menu acceptance complete');await delay(500);
});
