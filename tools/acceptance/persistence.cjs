// Read-only checks after restarting the disposable fixtures used by presentation/kits.
const path=require('node:path'),fs=require('node:fs'),assert=require('node:assert/strict');
const dependencies=process.env.EDX_CLIENT_DEPENDENCIES || path.resolve(__dirname,'../../.runtime-tests/client/node_modules');
const mc=require(path.join(dependencies,'minecraft-protocol'));
const nbt=require(path.join(dependencies,'prismarine-nbt'));
const data=require(path.join(dependencies,'minecraft-data'))('1.21.11');
const port=Number(process.argv[2]);
if(![25579,25580].includes(port))throw Error('Disposable loopback fixtures only');
const logPath=path.join(__dirname,`persistence-${port}-${Date.now()}.jsonl`),log=fs.createWriteStream(logPath);
const client=mc.createClient({host:'127.0.0.1',port,username:'DXAudit',auth:'offline',version:'1.21.11',clientSettings:{viewDistance:2}});
let ready=false,ended=false,window=null,opens=0,items=[];const messages=[];
const delay=ms=>new Promise(r=>setTimeout(r,ms));
const clean=x=>{try{return nbt.simplify(x);}catch{return x;}};
const emit=(event,payload)=>{const line=JSON.stringify({at:Date.now(),event,payload},(_,v)=>typeof v==='bigint'?String(v):v);log.write(line+'\n');console.log(line);};
async function wait(test,label){const started=Date.now();while(!test()){if(ended||Date.now()-started>20000)throw Error('Timeout: '+label);await delay(50);}}
client.on('position',p=>{client.write('teleport_confirm',{teleportId:p.teleportId});if(!ready){client.write('player_loaded',{});ready=true;}});
client.on('chunk_batch_finished',()=>client.write('chunk_batch_received',{chunksPerTick:8}));
client.on('system_chat',p=>{const body=JSON.stringify(clean(p.content));messages.push(body);emit('MESSAGE',clean(p.content));});
client.on('open_window',p=>{window=p.windowId;opens++;items=[];emit('OPEN',clean(p.windowTitle));});
client.on('window_items',p=>{if(p.windowId===window)items=p.items;});
client.on('error',e=>emit('ERROR',e.message));
client.on('end',reason=>{ended=true;emit('END',reason);});
async function command(text){emit('COMMAND',text);client.chat(text);await delay(650);}
async function preview(name){if(window!==null){client.write('close_window',{windowId:window});window=null;await delay(200);}const before=opens;await command('/kit preview '+name);await wait(()=>opens>before&&items.length>0,'saved preview '+name);}
(async()=>{
  await wait(()=>ready&&client.chat,'login');await delay(1500);
  let before=messages.length;await command('/balance');await wait(()=>messages.slice(before).some(m=>m.includes('2500.00')),'persisted owner balance');
  if(port===25580)for(let i=0;i<4;i++){before=messages.length;await command('/balance DXRegion'+i);await wait(()=>messages.slice(before).some(m=>m.includes('DXRegion'+i)&&m.includes('1000.00')),'conserved region balance '+i);}
  await preview('dx_acceptance');
  const sword=items.find(item=>item?.itemCount>0&&data.items[item.itemId]?.name==='diamond_sword');assert(sword,'saved kit sword');
  const components=sword.components;
  assert(components.some(c=>c.type==='custom_name'&&JSON.stringify(c.data).includes('DX Metadata')),'persisted name');
  assert(components.some(c=>c.type==='custom_data'&&clean(c.data).edx_probe===1),'persisted custom data');
  assert(components.some(c=>c.type==='custom_model_data'&&c.data.floats[0]===37),'persisted model data');
  assert(components.some(c=>c.type==='enchantments'&&c.data.enchantments.some(e=>e.level===3)),'persisted enchantment');
  await preview('starter');assert(items.some(i=>i?.itemCount>0&&data.items[i.itemId]?.name==='iron_sword'),'persisted XP tier upgrade');
  emit('PASS',{checks:['persisted-balance','persisted-kit-metadata','persisted-upgrade',...(port===25580?['four-conserved-region-balances']:[])],logPath});
})().catch(e=>{emit('FAIL',{message:e.message,stack:e.stack});process.exitCode=1;}).finally(async()=>{client.end('persistence checks complete');await delay(500);log.end();});
