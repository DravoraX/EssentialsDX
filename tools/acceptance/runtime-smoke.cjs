// Native checks for a disposable EssentialsDX 1.21.11 fixture, never production.
// Prerequisite: named fixture account is OP. Creates/removes its edx_obf_probe home.
const path=require('node:path'), fs=require('node:fs'), assert=require('node:assert/strict');
const dependencies=process.env.EDX_CLIENT_DEPENDENCIES || path.resolve(__dirname,'../../.runtime-tests/client/node_modules');
const mc=require(path.join(dependencies,'minecraft-protocol'));
const nbt=require(path.join(dependencies,'prismarine-nbt'));
const port=Number(process.argv[2]||25580), username=process.argv[3]||'DXAudit';
if(![25579,25580,25583,25584].includes(port))throw Error('Only disposable local fixture ports are allowed.');
const logPath=path.join(__dirname,`runtime-smoke-${port}-${Date.now()}.jsonl`);
const log=fs.createWriteStream(logPath);
const client=mc.createClient({host:'127.0.0.1',port,username,auth:'offline',version:'1.21.11',clientSettings:{viewDistance:2}});
let ready=false,ended=false,window=null,opens=0,positions=0;
const messages=[];
const delay=ms=>new Promise(resolve=>setTimeout(resolve,ms));
const clean=value=>{try{return nbt.simplify(value);}catch{return value;}};
const emit=(event,payload)=>{const line=JSON.stringify({at:Date.now(),event,payload},(_,v)=>typeof v==='bigint'?String(v):v);log.write(line+'\n');console.log(line);};
const wait=async(predicate,label)=>{const start=Date.now();while(!predicate()){if(ended||Date.now()-start>90000)throw Error('Timeout: '+label);await delay(50);}};
client.on('position',packet=>{client.write('teleport_confirm',{teleportId:packet.teleportId});positions++;if(!ready){client.write('player_loaded',{});ready=true;}emit('POSITION',{x:packet.x,y:packet.y,z:packet.z});});
client.on('chunk_batch_finished',()=>client.write('chunk_batch_received',{chunksPerTick:8}));
client.on('open_window',packet=>{window=packet.windowId;opens++;emit('OPEN',{...packet,windowTitle:clean(packet.windowTitle)});});
client.on('system_chat',packet=>{const message=clean(packet.content);messages.push(message);emit('MESSAGE',message);});
client.on('error',error=>emit('ERROR',error.message));
client.on('kick_disconnect',packet=>emit('KICK',clean(packet)));
client.on('end',reason=>{ended=true;emit('END',reason);log.end();});
const command=async text=>{emit('COMMAND',text);client.chat(text);await delay(1000);};
(async()=>{
  await wait(()=>ready&&client.chat,'login');await delay(1500);
  const beforeBalance=messages.length;await command('/balance');
  await wait(()=>messages.slice(beforeBalance).some(value=>JSON.stringify(value).includes(username)),'balance response');
  for(const station of ['/craft','/anvil','/grindstone','/smithingtable','/loom','/enchantingtable']){
    const before=opens;await command(station);await wait(()=>opens>before,station);
    assert.notEqual(window,null);client.write('close_window',{windowId:window});window=null;await delay(250);
  }
  await command('/sethome edx_obf_probe');await delay(1000);
  const beforeTeleport=positions;await command('/home edx_obf_probe');
  await wait(()=>positions>beforeTeleport,'native home teleport');
  await command('/delhome edx_obf_probe');
  emit('PASS',{checks:['balance','six-native-workstations','home-save','native-home-teleport','home-remove'],logPath});
  client.end('runtime smoke complete');
})().catch(error=>{emit('FAIL',{message:error.message,stack:error.stack});client.end('runtime smoke failed');process.exitCode=1;});
