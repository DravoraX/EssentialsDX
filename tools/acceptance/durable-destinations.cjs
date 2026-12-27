// Disposable loopback Paper/Folia fixtures ONLY. Uses the already-OP DXAudit account.
// Sets both fixture spawns to DXAudit's current location and creates/removes one test warp.
// A dated backup of locations.yml is retained beside this harness before any mutation.
const fs=require('node:fs'),path=require('node:path'),assert=require('node:assert/strict');
const deps=process.env.EDX_CLIENT_DEPENDENCIES;if(!deps)throw Error('Set EDX_CLIENT_DEPENDENCIES');
const mc=require(path.join(deps,'minecraft-protocol')),nbt=require(path.join(deps,'prismarine-nbt'));
const port=Number(process.argv[2]),fixtures={25579:'paper',25580:'folia'};
if(!fixtures[port])throw Error('Disposable Paper/Folia ports only');
const root=path.resolve(process.env.EDX_NATIVE_FIXTURES||'C:/Users/ZenBook/.codex/tmp/edx-native-20260915');
if(path.basename(root)!=='edx-native-20260915')throw Error('Unexpected fixture root');
const locations=path.join(root,fixtures[port],'plugins/EssentialsDX/data/locations.yml');
const stamp=Date.now(),logPath=path.join(__dirname,`durable-destinations-${port}-${stamp}.jsonl`);
const log=fs.createWriteStream(logPath);
const emit=(event,payload)=>{const line=JSON.stringify({at:Date.now(),event,payload});log.write(line+'\n');console.log(line);};
const backup=path.join(__dirname,`durable-destinations-${port}-${stamp}-before.yml`);
fs.copyFileSync(locations,backup,fs.constants.COPYFILE_EXCL);
// This parser intentionally reads only serializer-produced scalar coordinates, not arbitrary YAML.
function destination(name,depth){
  const lines=fs.readFileSync(locations,'utf8').split(/\r?\n/),prefix=' '.repeat(depth),start=lines.indexOf(prefix+name+':');
  if(start<0)return null;const out={};
  for(let i=start+1;i<lines.length;i++){
    if(lines[i].trim()&&!lines[i].startsWith(prefix+'  '))break;
    const match=lines[i].match(/^\s+(world|x|y|z|yaw|pitch): (.+)$/);
    if(match)out[match[1]]=match[1]==='world'?match[2]:Number(match[2]);
  }
  for(const key of ['world','x','y','z','yaw','pitch'])assert.ok(key in out,'Missing scalar '+key);
  return out;
}
const plain=x=>typeof x==='string'?x:Array.isArray(x)?x.map(plain).join(''):x&&typeof x==='object'?(x.text||x['']||'')+plain(x.extra||[]):'';
const caps='ᴀʙᴄᴅᴇꜰɢʜɪᴊᴋʟᴍɴᴏᴘǫʀꜱᴛᴜᴠᴡxʏᴢ',abc='abcdefghijklmnopqrstuvwxyz';
const normalize=t=>t.toLowerCase().replace(/[ᴀʙᴄᴅᴇꜰɢʜɪᴊᴋʟᴍɴᴏᴘǫʀꜱᴛᴜᴠᴡʏᴢ]/g,c=>abc[caps.indexOf(c)]).replace(/ғ/g,'f');
const client=mc.createClient({host:'127.0.0.1',port,username:'DXAudit',auth:'offline',version:'1.21.11',clientSettings:{viewDistance:2}});
let ready=false,ended=false,window=null;const messages=[];
client.on('position',p=>{client.write('teleport_confirm',{teleportId:p.teleportId});if(!ready)client.write('player_loaded',{});ready=true;});
client.on('chunk_batch_finished',()=>client.write('chunk_batch_received',{chunksPerTick:8}));
client.on('open_window',p=>{window=p.windowId;});
client.on('system_chat',p=>{let raw;try{raw=nbt.simplify(p.content);}catch{raw=p.content;}const text=normalize(plain(raw));messages.push(text);emit('CHAT',text);});
client.on('error',e=>emit('ERROR',e.message));client.on('end',reason=>{ended=true;emit('END',reason);});
const delay=ms=>new Promise(r=>setTimeout(r,ms));
async function wait(test,label){const start=Date.now();while(!test()){if(ended||Date.now()-start>45000)throw Error('Timeout: '+label);await delay(25);}}
async function command(text,needle){const start=messages.length;emit('COMMAND',text);client.chat(text);await wait(()=>messages.slice(start).some(t=>t.includes(needle)),text);}
(async()=>{
  await wait(()=>ready&&client.chat,'login');await delay(3000);
  if(window!==null)client.write('close_window',{windowId:window});
  assert.equal(destination('edx_durable_warp',2),null,'Test warp must not exist');
  await command('/setwarp edx_durable_warp','warp edx_durable_warp saved');
  const warp=destination('edx_durable_warp',2);assert.ok(warp,'Acknowledged warp not on disk');
  await command('/setwarp edx_durable_warp','warp edx_durable_warp saved');assert.deepEqual(destination('edx_durable_warp',2),warp);
  await command('/setspawn','server spawn saved');assert.deepEqual(destination('spawn',0),warp);
  await command('/setfirstspawn','first-join spawn saved');assert.deepEqual(destination('first-spawn',0),warp);
  await command('/delwarp edx_durable_warp','warp edx_durable_warp deleted');assert.equal(destination('edx_durable_warp',2),null);
  await command('/setwarp bad.name','warp names may contain');assert.equal(destination('bad.name',2),null);
  emit('PASS',{checks:['warp-save-before-confirmation','warp-update','spawn-save-before-confirmation','first-spawn-save-before-confirmation','warp-delete-before-confirmation','invalid-name-rejected'],backup,logPath});
})().catch(e=>{emit('FAIL',{message:e.message,stack:e.stack});process.exitCode=1;}).finally(async()=>{if(!ended)client.end('destination checks complete');await delay(500);log.end();});
