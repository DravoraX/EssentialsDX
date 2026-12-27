// Disposable Paper/Folia fixtures only. Checks a saved profile while the player is still online.
const fs=require('node:fs'),path=require('node:path'),assert=require('node:assert/strict');
const dependencies=process.env.EDX_CLIENT_DEPENDENCIES;
if(!dependencies)throw Error('Set EDX_CLIENT_DEPENDENCIES');
const mc=require(path.join(dependencies,'minecraft-protocol'));
const fixtures={25579:'paper',25580:'folia'},port=Number(process.argv[2]);
if(!fixtures[port])throw Error('Disposable Paper/Folia fixture port required');
const root=path.resolve(process.env.EDX_NATIVE_FIXTURES||'C:/Users/ZenBook/.codex/tmp/edx-native-20260915');
if(path.basename(root)!=='edx-native-20260915')throw Error('Unexpected fixture root');
const file=path.join(root,fixtures[port],'plugins/EssentialsDX/data/profiles.yml');
const playerId='80a81c62-b964-31eb-815b-a016c58cb9b2'; // Fixture DXAudit offline UUID.
const output=path.join(__dirname,`profile-checkpoint-${port}-${Date.now()}.jsonl`);
const log=fs.createWriteStream(output);
function emit(event,value){const line=JSON.stringify({at:Date.now(),event,value});log.write(line+'\n');console.log(line);}
function saved(){
  const yaml=fs.readFileSync(file,'utf8');
  const section=yaml.match(new RegExp('^  '+playerId+':\\r?\\n((?:    [^\\r\\n]*\\r?\\n)*)','m'));
  assert(section,'Fixture profile missing');
  const value=field=>Number(section[1].match(new RegExp('^    '+field+': (\\d+)\\r?$','m'))?.[1]);
  return {playtime:value('playtime-millis'),lastSeen:value('last-seen')};
}
const before=saved(); emit('BEFORE',before);
const client=mc.createClient({host:'127.0.0.1',port,username:'DXAudit',auth:'offline',version:'1.21.11',clientSettings:{viewDistance:2}});
let ready=false,ended=false;
client.on('position',p=>{client.write('teleport_confirm',{teleportId:p.teleportId});if(!ready)client.write('player_loaded',{});ready=true;});
client.on('chunk_batch_finished',()=>client.write('chunk_batch_received',{chunksPerTick:8}));
client.on('end',reason=>{ended=true;emit('END',reason);});
client.on('error',failure=>emit('ERROR',failure.message));
const delay=ms=>new Promise(resolve=>setTimeout(resolve,ms));
(async()=>{
  const started=Date.now();while(!ready){if(ended||Date.now()-started>60000)throw Error('Login did not finish');await delay(100);}
  emit('ONLINE',{});await delay(3000);
  while(true){
    if(ended)throw Error('Player disconnected before checkpoint');
    const now=saved();
    if(now.playtime>=before.playtime+2000 && now.lastSeen>=started+2000){
      emit('PASS',{before,after:now,playerStillOnline:!ended,output});break;
    }
    if(Date.now()-started>95000)throw Error('Online playtime was not checkpointed within 95 seconds');
    await delay(500);
  }
})().catch(failure=>{emit('FAIL',{message:failure.message,stack:failure.stack});process.exitCode=1;})
  .finally(async()=>{if(!ended)client.end('profile checkpoint accepted');await delay(500);log.end();});
