// Use only with restart-fixture.ps1 and EXTERNAL mode, on the disposable loopback fixture.
const path=require('node:path'),fs=require('node:fs'),assert=require('node:assert/strict');
const deps=process.env.EDX_CLIENT_DEPENDENCIES;
if(!deps || process.env.EDX_TEST_RESTART_SUPERVISOR!=='one-relaunch')throw Error('Explicit disposable supervisor acknowledgement required');
const mc=require(path.join(deps,'minecraft-protocol')),nbt=require(path.join(deps,'prismarine-nbt'));
const port=Number(process.argv[2]);if(port!==25580)throw Error('Disposable Folia port only');
const logPath=path.join(__dirname,`restart-${port}-${Date.now()}.jsonl`),log=fs.createWriteStream(logPath);
const emit=(event,payload)=>{const line=JSON.stringify({at:Date.now(),event,payload});console.log(line);log.write(line+'\n');};
const delay=ms=>new Promise(resolve=>setTimeout(resolve,ms));
const clean=value=>{try{return nbt.simplify(value);}catch{return value;}};
const plain=v=>typeof v==='string'?v:Array.isArray(v)?v.map(plain).join(''):v&&typeof v==='object'?(v.text||v['']||v.translate||'')+plain(v.extra):'';
const clients=[];
function connect(){
  const client=mc.createClient({host:'127.0.0.1',port,username:'DXAudit',auth:'offline',version:'1.21.11',clientSettings:{viewDistance:2}});
  const state={client,ready:false,ended:false,titles:[],subtitles:[],messages:[]};clients.push(state);
  client.on('position',p=>{client.write('teleport_confirm',{teleportId:p.teleportId});if(!state.ready){client.write('player_loaded',{});state.ready=true;emit('LOGIN',{});}});
  client.on('chunk_batch_finished',()=>client.write('chunk_batch_received',{chunksPerTick:8}));
  client.on('set_title_text',p=>{const text=plain(clean(p.text));state.titles.push(text);emit('TITLE',text);});
  client.on('set_title_subtitle',p=>{const text=plain(clean(p.text));state.subtitles.push(text);emit('SUBTITLE',text);});
  client.on('system_chat',p=>{const text=plain(clean(p.content));state.messages.push(text);emit('CHAT',text);});
  client.on('error',e=>emit('CONNECTION_EVENT',e.message));
  client.on('end',reason=>{state.ended=true;emit('END',reason);});
  return state;
}
async function wait(test,label,timeout=120000){const start=Date.now();while(!test()){if(Date.now()-start>timeout)throw Error('Timeout: '+label);await delay(100);}}
(async()=>{
  const first=connect();await wait(()=>first.ready&&first.client.chat,'first login');await delay(2000);
  emit('COMMAND','/restart');first.client.chat('/restart');await delay(1000);
  assert(!first.ended,'First command must not stop the server');
  emit('COMMAND','/restart confirm');first.client.chat('/restart confirm');
  await wait(()=>first.ended,'graceful restart disconnect',45000);
  assert.deepEqual(first.subtitles.map(text=>text.match(/([1-5])s$/)?.[1]).filter(Boolean),['5','4','3','2','1']);
  assert(first.titles.some(text=>/^[Rʀ]ᴇsᴛᴀʀᴛɪɴɢ$/.test(text)),'Final restart title must precede shutdown');
  // Wait for a new accepting process before reconnecting; do not create repeated login attempts.
  await delay(8000);const start=Date.now();
  while(true){
    const pong=await new Promise(resolve=>mc.ping({host:'127.0.0.1',port,closeTimeout:3000},(error,result)=>resolve(error?null:result)));
    if(pong)break;
    if(Date.now()-start>180000)throw Error('Supervisor did not relaunch');
    await delay(3000);
  }
  const second=connect();await wait(()=>second.ready&&second.client.chat,'reconnected after restart');await delay(2000);
  second.client.chat('/balance');await wait(()=>second.messages.some(text=>text.includes('2500.00')),'persisted balance after restart');
  emit('PASS',{checks:['same-sender-confirmation','restart-titles-5-to-1','final-title','graceful-disconnect','external-relaunch','reconnect','balance-persistence'],logPath});
})().catch(error=>{emit('FAIL',{message:error.message,stack:error.stack});process.exitCode=1;}).finally(async()=>{clients.forEach(s=>s.client.end('restart QA complete'));await delay(500);log.end();});
