// Local disposable fixture ONLY. Requires private SpigotRtpAcceptanceFixture addon.
// The 0..16-block test annuli lie inside independently decoded FULL 9x9 native neighbourhoods.
// Not fresh-generation support, full-world pregeneration, representative network load or visual QA.
const fs=require('node:fs'),path=require('node:path'),assert=require('node:assert/strict');
const deps=process.env.EDX_CLIENT_DEPENDENCIES;if(!deps)throw Error('Set EDX_CLIENT_DEPENDENCIES');
const mc=require(path.join(deps,'minecraft-protocol')),nbt=require(path.join(deps,'prismarine-nbt'));
const folder=path.resolve(__dirname,'../../private/acceptance-20261015-recovery/native');fs.mkdirSync(folder,{recursive:true});
const log=fs.createWriteStream(path.join(folder,`spigot-generated-rtp-${Date.now()}.jsonl`),{flags:'wx'});
const emit=(event,value)=>{const line=JSON.stringify({at:Date.now(),event,value});log.write(line+'\n');console.log(line);};
const c=mc.createClient({host:'127.0.0.1',port:25583,username:'DXAudit',auth:'offline',version:'1.21.11',clientSettings:{viewDistance:2}});
const abc='abcdefghijklmnopqrstuvwxyz',caps='ᴀʙᴄᴅᴇꜰɢʜɪᴊᴋʟᴍɴᴏᴘǫʀsᴛᴜᴠᴡxʏᴢ';
const plain=x=>typeof x==='string'?x:Array.isArray(x)?x.map(plain).join(''):x&&typeof x==='object'?(x.text||x['']||x.translate||'')+plain(x.extra||[]):'';
const fold=x=>plain(x).toLowerCase().replace(/[ᴀʙᴄᴅᴇꜰғɢʜɪᴊᴋʟᴍɴᴏᴘǫʀᴛᴜᴠᴡʏᴢ]/g,c=>c==='ғ'?'f':abc[caps.indexOf(c)]);
const messages=[],titles=[];let ready=false,loading=true,ended=false,position=null,positions=0,controlled=false;
c.on('respawn',()=>loading=true);c.on('position',p=>{c.write('teleport_confirm',{teleportId:p.teleportId});if(loading){c.write('player_loaded',{});loading=false;}ready=true;positions++;position={x:p.x,y:p.y,z:p.z};emit('POSITION',position);});
c.on('chunk_batch_finished',()=>c.write('chunk_batch_received',{chunksPerTick:8}));
c.on('system_chat',p=>{const text=fold(nbt.simplify(p.content));messages.push(text);emit('CHAT',text);});
c.on('set_title_text',p=>{const text=fold(nbt.simplify(p.text));titles.push({at:Date.now(),text});emit('TITLE',text);});
c.on('error',e=>emit('CLIENT_ERROR',e.message));c.on('end',reason=>{ended=true;emit('END',reason);});
const delay=ms=>new Promise(r=>setTimeout(r,ms));
async function wait(predicate,label,timeout=45000){const start=Date.now();while(!predicate()){if(ended||Date.now()-start>timeout)throw Error('Timeout/disconnect: '+label);await delay(40);}}
async function command(text,predicate){const from=messages.length;emit('COMMAND',text);c.chat(text);await wait(()=>messages.slice(from).some(predicate),text);}
(async()=>{
 await wait(()=>ready,'login');await delay(2000);
 for(const [world,x,z]of [['overworld',-72,-72],['nether',-1016,-712],['end',2728,-2840]]){
  await command('/edxrtpfixture '+world,t=>t.includes('fixture_border_ready '+world));controlled=true;
  const before=positions,from=messages.length,titleStart=titles.length,start=Date.now();c.chat('/rtp '+world);emit('COMMAND','/rtp '+world);
  await wait(()=>positions>before&&messages.slice(from).some(t=>t.includes('teleport complete')),'generated '+world+' arrival');
  const distance=Math.hypot(position.x-x,position.z-z);assert(distance<=16.001,'Inside configured generated annulus');
  const countdown=titles.slice(titleStart);assert.deepEqual(countdown.map(t=>Number(t.text.match(/(\d+)\s*$/)?.[1])),[5,4,3,2,1]);
  assert(Date.now()-countdown[0].at>=4500,'Configured title warm-up completed before arrival');
  for(let i=0;i<100;i++){assert(!ended,'Client remained connected after arrival');await delay(100);}
  emit('RTP_PASS',{world,position,distance,titleCountdown:[5,4,3,2,1],milliseconds:Date.now()-start,connectedAfterArrivalMilliseconds:10000});
 }
 emit('PASS',{checks:['pregenerated-overworld','pregenerated-nether','pregenerated-end','five-title-countdown-each','in-annulus-arrival','connected-after-each'],scope:'small explicit generated neighborhoods; not fresh generation or capacity certification'});
})().catch(e=>{emit('FAIL',{message:e.message,stack:e.stack});process.exitCode=1;}).finally(async()=>{
 if(controlled&&!ended){try{await command('/edxrtpfixture restore',t=>t.includes('fixture_borders_restored'));emit('RESTORED','original world-border centers');}catch(e){emit('CLEANUP_FAILURE',e.message);process.exitCode=1;}}
 if(!ended)c.end('generated Spigot acceptance complete');await delay(300);log.end();
});
