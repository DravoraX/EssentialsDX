// Disposable loopback fixtures only. Creates an audited report and a temporary mute,
// then revokes it. prepare-mute intentionally leaves a one-day test mute for
// verify-mute after restart; that mode revokes it. Never run on a live server.
// Uses existing OP DXAudit and unprivileged DXNoPerm accounts.
const path = require('node:path'), fs = require('node:fs'), assert = require('node:assert/strict');
const deps = process.env.EDX_CLIENT_DEPENDENCIES;
if (!deps) throw Error('Set EDX_CLIENT_DEPENDENCIES to the disposable client node_modules.');
const mc = require(path.join(deps, 'minecraft-protocol')), nbt = require(path.join(deps, 'prismarine-nbt'));
const port = Number(process.argv[2] || 25580);
if (![25579, 25580].includes(port)) throw Error('Only disposable loopback ports are allowed.');
const run = String(Date.now()), logPath = path.join(__dirname, `moderation-diagnostics-${port}-${run}.jsonl`);
const log = fs.createWriteStream(logPath), delay = ms => new Promise(r => setTimeout(r, ms));
const emit = (event, payload) => { const line = JSON.stringify({at: Date.now(), event, payload}); log.write(line+'\n'); console.log(line); };
const letters = 'ᴀʙᴄᴅᴇꜰɢʜɪᴊᴋʟᴍɴᴏᴘǫʀꜱᴛᴜᴠᴡxʏᴢ', alphabet = 'abcdefghijklmnopqrstuvwxyz';
const normalize = s => s.toLowerCase().replace(/[ᴀʙᴄᴅᴇꜰɢʜɪᴊᴋʟᴍɴᴏᴘǫʀꜱᴛᴜᴠᴡʏᴢ]/g, c => alphabet[letters.indexOf(c)]).replace(/ғ/g,'f').replace(/s/g,'s');
const flatten = x => typeof x === 'string' ? x : Array.isArray(x) ? x.map(flatten).join('') : x && typeof x === 'object' ? (x.text || x[''] || '') + flatten(x.extra || []) + (x.translate || '') : '';
function bot(username) {
  const client = mc.createClient({host:'127.0.0.1', port, username, auth:'offline', version:'1.21.11', clientSettings:{viewDistance:2}});
  const state = {client, ready:false, ended:false, messages:[], rawMessages:[]};
  client.on('position', p => {client.write('teleport_confirm',{teleportId:p.teleportId}); if(!state.ready){client.write('player_loaded',{});state.ready=true;}});
  client.on('chunk_batch_finished', () => client.write('chunk_batch_received',{chunksPerTick:8}));
  client.on('system_chat', p => {let content;try{content=nbt.simplify(p.content);}catch{content=p.content;}
    const text=flatten(content);state.messages.push(normalize(text));state.rawMessages.push(text);emit('MESSAGE',{username,text,raw:content});});
  client.on('error', e => emit('ERROR',{username,message:e.message}));
  client.on('kick_disconnect', p => emit('KICK',{username,reason:JSON.stringify(p)}));
  client.on('end', reason => {state.ended=true;emit('END',{username,reason});});
  return state;
}
const staff = bot('DXAudit'); let target;
async function wait(predicate,label,timeout=30000){const start=Date.now();while(!predicate()){if(Date.now()-start>timeout)throw Error('Timeout: '+label);await delay(50);}}
async function command(state,text,predicate){const before=state.messages.length;emit('COMMAND',{user:state.client.username,text});state.client.chat(text);
  await wait(()=>state.messages.slice(before).some(predicate),text);await delay(400);return state.messages.slice(before).join('\n');}
(async()=>{
  await wait(()=>staff.ready && staff.client.chat,'staff login',90000);
  await delay(4500); // Respect the fixture's per-address login throttle.
  target = bot('DXNoPerm');
  await wait(()=>staff.ready && target.ready && staff.client.chat && target.client.chat,'login',90000);await delay(2000);
  if(process.argv[3]==='prepare-mute') {
    const reason=`Persistence-mute-${run}`;
    await command(staff,`/tempmute DXNoPerm 1d ${reason}`,t=>t.includes('dxnoperm')&&t.includes('1d')&&!t.includes('saving'));
    emit('PASS',{checks:['persistent-mute-prepared'],reason,logPath});return;
  }
  if(process.argv[3]==='verify-mute') {
    const reason=process.argv[4];assert.match(reason,/^Persistence-mute-\d+$/);
    await command(target,`native-restart-mute-probe-${run}`,t=>t.includes(reason.toLowerCase())&&t.includes('muted'));
    await command(staff,'/unmute DXNoPerm Persistence verified after restart',t=>t.includes('revoked'));
    emit('PASS',{checks:['active-mute-enforced-after-native-restart','persistent-mute-revoked'],reason,logPath});return;
  }
  if(process.argv[3]==='verify') {
    const id=process.argv[4];assert.match(id,/^[0-9a-f-]{36}$/);
    const result=await command(staff,`/cases view ${id}`,t=>t.includes(id));assert.ok(result.includes('closed'));assert.ok(result.includes('native-evidence'));
    await command(staff,`/cases audit ${id}`,t=>t.includes('appeal'));
    emit('PASS',{checks:['case-survives-native-restart','case-audit-survives-native-restart'],caseId:id,logPath});return;
  }
  let text=await command(staff,'/edx permissions check DXNoPerm heal others',t=>t.includes('essentialsdx.command.heal.others'));
  assert.ok(text.includes('blocked'));assert.ok(text.includes('essentialsdx.command.heal'));
  await command(staff,'/edx doctor rtp nether',t=>t.includes('destinations.nether'));
  await command(staff,'/edx doctor report',t=>t.includes('java-major'));
  for(const denied of ['/report DXAudit test report','/cases list','/edx permissions check DXAudit heal'])
    await command(target,denied,t=>t.includes('permission') || t.includes('command.unknown.command'));
  text=await command(staff,`/report DXNoPerm Acceptance case ${run}`,t=>t.includes('no automatic punishment'));
  const id=text.match(/[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}/)?.[0];assert.ok(id,'durable case ID');
  for(const change of ['assign',`evidence native-evidence-${run}`,`appeal appeal-${run}`,`note correction-${run}`,`close completed-${run}`]){
    const [action,...details]=change.split(' ');
    await command(staff,`/cases ${action} ${id} ${details.join(' ')}`.trim(),t=>t.includes('revision'));
  }
  text=await command(staff,`/cases view ${id}`,t=>t.includes(id));assert.ok(text.includes('closed'));assert.ok(text.includes(`native-evidence-${run}`));
  await command(staff,`/cases audit ${id}`,t=>t.includes('correction-'));
  const muteStart=staff.messages.length;
  await command(staff,`/tempmute DXNoPerm 10m Acceptance-mute-${run}`,t=>t.includes('dxnoperm') && t.includes('10m') && !t.includes('saving'));
  assert.ok(staff.rawMessages.slice(muteStart).some(t=>/[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}/.test(t)),'copyable punishment reference');
  await command(target,`native-muted-probe-${run}`,t=>t.includes(`acceptance-mute-${run}`));
  await command(staff,`/unmute DXNoPerm Accepted-appeal-${run}`,t=>t.includes('revok') || t.includes('removed'));
  emit('PASS',{checks:['permission-inspector','rtp-doctor','privacy-report','unprivileged-denials','durable-report','assignment','evidence','appeal','audited-correction','case-close','cross-player-mute','mute-enforcement','audited-revocation'],caseId:id,logPath});
})().catch(e=>{emit('FAIL',{message:e.message,stack:e.stack});process.exitCode=1;}).finally(async()=>{
  staff.client.end('acceptance finished');target?.client.end('acceptance finished');await delay(750);log.end();
});
