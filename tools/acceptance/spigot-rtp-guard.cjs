// Disposable Spigot loopback fixture only. Expected refusal when candidate neighborhoods are NOT pregenerated.
// Not a success-throughput benchmark or a complete generated-world RTP acceptance test.
const fs=require('node:fs'),path=require('node:path'),assert=require('node:assert/strict');
const deps=process.env.EDX_CLIENT_DEPENDENCIES;if(!deps)throw Error('Set EDX_CLIENT_DEPENDENCIES');
const mc=require(path.join(deps,'minecraft-protocol')),nbt=require(path.join(deps,'prismarine-nbt'));
const mode=process.argv[2]||'refuse';if(!['refuse','generated'].includes(mode))throw Error('Use refuse|generated');
const root='C:/Users/ZenBook/.codex/tmp/edx-native-20260915/spigot';
const evidence=path.resolve(__dirname,'../../private/build-20261009-reliability/native');fs.mkdirSync(evidence,{recursive:true});
const log=fs.createWriteStream(path.join(evidence,`spigot-rtp-guard-${Date.now()}.jsonl`),{flags:'wx'});
const emit=(event,value)=>{const line=JSON.stringify({at:Date.now(),event,value});log.write(line+'\n');console.log(line);};
const abc='abcdefghijklmnopqrstuvwxyz',caps='ᴀʙᴄᴅᴇꜰɢʜɪᴊᴋʟᴍɴᴏᴘǫʀsᴛᴜᴠᴡxʏᴢ';
const flatten=x=>typeof x==='string'?x:Array.isArray(x)?x.map(flatten).join(''):x&&typeof x==='object'?(x.text||x['']||'')+flatten(x.extra||[]):'';
const fold=x=>flatten(x).toLowerCase().replace(/[ᴀʙᴄᴅᴇꜰғɢʜɪᴊᴋʟᴍɴᴏᴘǫʀᴛᴜᴠᴡʏᴢ]/g,c=>c==='ғ'?'f':abc[caps.indexOf(c)]);
const client=mc.createClient({host:'127.0.0.1',port:25583,username:'DXAudit',auth:'offline',version:'1.21.11',clientSettings:{viewDistance:2}});
let ready=false,ended=false,positions=0;const messages=[];const delay=ms=>new Promise(r=>setTimeout(r,ms));
async function wait(predicate,label){const start=Date.now();while(!predicate()){if(ended||Date.now()-start>40000)throw Error('Timeout/disconnect: '+label);await delay(30);}}
client.on('position',p=>{client.write('teleport_confirm',{teleportId:p.teleportId});positions++;if(!ready){client.write('player_loaded',{});ready=true;}});
client.on('respawn',()=>ready=false);
client.on('chunk_batch_finished',()=>client.write('chunk_batch_received',{chunksPerTick:8}));
client.on('system_chat',p=>{let raw;try{raw=nbt.simplify(p.content)??p.content;}catch{raw=p.content;}const text=fold(raw);messages.push(text);emit('CHAT',text);});
client.on('end',reason=>{ended=true;emit('END',reason);});client.on('error',e=>emit('CLIENT_ERROR',e.message));
function locations(){const keys=[];for(const relative of ['world/region','world_nether/DIM-1/region','world_the_end/DIM1/region']){
 const dir=path.join(root,relative);if(!fs.existsSync(dir))continue;
 for(const file of fs.readdirSync(dir).filter(n=>/^r\.-?\d+\.-?\d+\.mca$/.test(n))){const fd=fs.openSync(path.join(dir,file),'r');const header=Buffer.alloc(4096);try{fs.readSync(fd,header,0,4096,0);}finally{fs.closeSync(fd);}for(let i=0;i<1024;i++)if(header.readUInt32BE(i*4)!==0)keys.push(relative+'/'+file+':'+i);}
 }return keys.sort();}
(async()=>{
 await wait(()=>ready,'login');await delay(3000);const before=locations(),positionBaseline=positions;
 if(mode==='generated'){
  const started=Date.now();client.chat('/rtp overworld');await wait(()=>positions>positionBaseline,'pre-generated Overworld travel');
  for(let n=0;n<100;n++){await delay(100);assert(!ended,'Client stays connected after pre-generated travel');}
  emit('PASS',{checks:['native-pre-generated-overworld-RTP','client-connected-ten-seconds-after-arrival'],milliseconds:Date.now()-started});return;
 }
 for(const world of ['overworld','nether','end']){
  const from=messages.length,start=Date.now();client.chat('/rtp '+world);emit('COMMAND','/rtp '+world);
  await wait(()=>messages.slice(from).some(t=>t.includes('no safe location')),'guarded '+world);
  assert(messages.slice(from).some(t=>t.includes('pre-generated-neighborhood')),'Owner-facing configuration key');
  assert.equal(positions,positionBaseline,'Rejected candidate did not teleport');assert(!ended,'Client remains connected');
  emit('REFUSAL_PASS',{world,milliseconds:Date.now()-start});
 }
 await delay(1000);const after=locations(),added=after.filter(k=>!before.includes(k));assert.deepEqual(added,[],'No persisted new chunk locations during requests');
 emit('PASS',{checks:['three-destination-safe-refusal','plain-English-config-key','no-client-disconnect','no-teleport','no-new-persisted-chunk-locations'],baseline:before.length});
})().catch(e=>{emit('FAIL',{message:e.message,stack:e.stack});process.exitCode=1;}).finally(async()=>{if(!ended)client.end('Spigot guard acceptance complete');await delay(300);log.end();});
