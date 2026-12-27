// Disposable Paper/Folia fixtures only; uses existing OP DXAudit/DXRegion1 and
// unprivileged DXNoPerm. Never changes permissions or grants OP.
const path=require('node:path'),fs=require('node:fs'),assert=require('node:assert/strict');
const deps=process.env.EDX_CLIENT_DEPENDENCIES;if(!deps)throw Error('Set EDX_CLIENT_DEPENDENCIES');
const mc=require(path.join(deps,'minecraft-protocol')),nbt=require(path.join(deps,'prismarine-nbt'));
const port=Number(process.argv[2]);if(![25579,25580].includes(port))throw Error('Disposable ports only');
const logPath=path.join(__dirname,`tpa-auto-${port}-${Date.now()}.jsonl`),log=fs.createWriteStream(logPath);
const emit=(event,payload)=>{const line=JSON.stringify({at:Date.now(),event,payload});log.write(line+'\n');console.log(line);};
const delay=ms=>new Promise(r=>setTimeout(r,ms));
const plain=x=>typeof x==='string'?x:Array.isArray(x)?x.map(plain).join(''):x&&typeof x==='object'?(x.text||x['']||'')+plain(x.extra||[])+(x.translate||''):'';
const caps='ᴀʙᴄᴅᴇꜰɢʜɪᴊᴋʟᴍɴᴏᴘǫʀꜱᴛᴜᴠᴡxʏᴢ',alphabet='abcdefghijklmnopqrstuvwxyz';
const normalize=t=>t.toLowerCase().replace(/[ᴀʙᴄᴅᴇꜰɢʜɪᴊᴋʟᴍɴᴏᴘǫʀꜱᴛᴜᴠᴡʏᴢ]/g,c=>alphabet[caps.indexOf(c)]).replace(/ғ/g,'f');
const bots=[];
function bot(username){
  const client=mc.createClient({host:'127.0.0.1',port,username,auth:'offline',version:'1.21.11',clientSettings:{viewDistance:2}});
  const state={client,username,ready:false,ended:false,positions:0,messages:[],titles:[],loading:true};bots.push(state);
  client.on('respawn',()=>state.loading=true);
  client.on('position',p=>{client.write('teleport_confirm',{teleportId:p.teleportId});if(state.loading){client.write('player_loaded',{});state.loading=false;}state.ready=true;state.positions++;});
  client.on('chunk_batch_finished',()=>client.write('chunk_batch_received',{chunksPerTick:8}));
  client.on('set_title_text',p=>{let value;try{value=nbt.simplify(p.text);}catch{value=p.text;}state.titles.push(plain(value));});
  client.on('system_chat',p=>{let value;try{value=nbt.simplify(p.content);}catch{value=p.content;}const text=normalize(plain(value));state.messages.push(text);emit('CHAT',{username,text});});
  client.on('error',e=>emit('ERROR',{username,message:e.message}));
  client.on('end',reason=>{state.ended=true;emit('END',{username,reason});});return state;
}
async function wait(predicate,label,timeout=30000){const start=Date.now();while(!predicate()){if(Date.now()-start>timeout)throw Error('Timeout: '+label);await delay(50);}}
async function login(username){const state=bot(username);await wait(()=>state.ready&&state.client.chat,username+' login',90000);await delay(4500);return state;}
async function command(state,text,predicate){assert.ok(!state.ended);const start=state.messages.length;emit('COMMAND',{username:state.username,text});state.client.chat(text);await wait(()=>state.messages.slice(start).some(predicate),text);await delay(400);return state.messages.slice(start).join('\n');}
(async()=>{
  const sender=await login('DXAudit');let target=await login('DXRegion1');
  await command(target,'/tpaauto status',t=>t.includes('auto tpa off'));
  await command(target,'/tpaauto on',t=>t.includes('auto tpa on'));
  const moved=sender.positions,notices=sender.messages.length,titleStart=sender.titles.length,started=Date.now();
  await command(sender,'/tpa DXRegion1',t=>t.includes('request sent'));
  await wait(()=>sender.positions>moved&&sender.messages.slice(notices).some(t=>t.includes('teleport complete')),'automatic teleport with normal countdown',45000);
  assert.ok(Date.now()-started>=4500,'automatic acceptance retained the configured warm-up');
  assert.deepEqual(sender.titles.slice(titleStart).map(t=>t.match(/([1-5])$/)?.[1]),['5','4','3','2','1']);
  emit('AUTO_ACCEPT_PASS',{});
  const targetPositions=target.positions,targetMessages=target.messages.length;
  await command(sender,'/tpahere DXRegion1',t=>t.includes('request sent'));
  await wait(()=>target.messages.slice(targetMessages).some(t=>t.includes('wants to teleport')),'manual here request');
  await delay(2000);assert.equal(target.positions,targetPositions,'tpahere did not move recipient');
  assert.ok(!target.messages.slice(targetMessages).some(t=>t.includes('request accepted')));
  await command(target,'/tpdeny DXAudit',t=>t.includes('denied'));
  await command(target,'/tpaauto off',t=>t.includes('auto tpa off'));
  const manualMessages=target.messages.length;
  await command(sender,'/tpa DXRegion1',t=>t.includes('request sent'));
  await wait(()=>target.messages.slice(manualMessages).some(t=>t.includes('wants to teleport')),'off leaves manual request');
  await command(sender,'/tpcancel',t=>t.includes('cancelled'));
  await command(target,'/tpaauto on',t=>t.includes('auto tpa on'));
  target.client.end('test session reset');await wait(()=>target.ended,'disconnect');await delay(4500);
  target=await login('DXRegion1');await command(target,'/tpaauto status',t=>t.includes('auto tpa off'));
  const unprivileged=await login('DXNoPerm');
  await command(unprivileged,'/tpaauto on',t=>t.includes('permission')||t.includes('command.unknown.command'));
  const report=await command(sender,'/edx permissions check DXNoPerm tpaauto',t=>t.includes('essentialsdx.command.tpaauto'));
  assert.ok(report.includes('teleport-request permission')&&report.includes('essentialsdx.command.tpa'));
  emit('PASS',{checks:['automatic-incoming-tpa','normal-teleport-countdown','tpahere-remains-manual','explicit-off','disconnect-resets-consent','non-op-denied','additional-permission-explained'],logPath});
})().catch(e=>{emit('FAIL',{message:e.message,stack:e.stack});process.exitCode=1;}).finally(async()=>{bots.forEach(b=>{if(!b.ended)b.client.end('acceptance complete');});await delay(750);log.end();});
