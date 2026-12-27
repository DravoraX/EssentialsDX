// Disposable loopback fixtures only. Saves both spawn locations and a reviewed
// appearance toggle in one wizard transaction; restores the appearance toggle.
const path=require('node:path'),fs=require('node:fs'),assert=require('node:assert/strict');
const dependencies=process.env.EDX_CLIENT_DEPENDENCIES;
if(!dependencies)throw Error('Set EDX_CLIENT_DEPENDENCIES to the disposable client node_modules');
const mc=require(path.join(dependencies,'minecraft-protocol')),nbt=require(path.join(dependencies,'prismarine-nbt'));
const data=require(path.join(dependencies,'minecraft-data'))('1.21.11');
const port=Number(process.argv[2]);if(![25579,25580,25583,25584].includes(port))throw Error('Disposable ports only');
const logPath=path.join(__dirname,`setup-transaction-${port}-${Date.now()}.jsonl`),log=fs.createWriteStream(logPath);
const clean=x=>{try{return nbt.simplify(x);}catch{return x;}};
const plain=x=>typeof x==='string'?x:Array.isArray(x)?x.map(plain).join(''):x&&typeof x==='object'?(x.text||x['']||'')+plain(x.extra||[]):'';
const alphabet='abcdefghijklmnopqrstuvwxyz',caps='ᴀʙᴄᴅᴇꜰɢʜɪᴊᴋʟᴍɴᴏᴘǫʀꜱᴛᴜᴠᴡxʏᴢ';
const normalize=text=>text.toLowerCase().replace(/[ᴀʙᴄᴅᴇꜰɢʜɪᴊᴋʟᴍɴᴏᴘǫʀꜱᴛᴜᴠᴡʏᴢ]/g,c=>alphabet[caps.indexOf(c)]).replace(/ғ/g,'f');
const emit=(event,payload)=>{const line=JSON.stringify({at:Date.now(),event,payload},(_,v)=>typeof v==='bigint'?String(v):v);log.write(line+'\n');if(event!=='CHAT')console.log(line);};
const delay=ms=>new Promise(resolve=>setTimeout(resolve,ms));
const client=mc.createClient({host:'127.0.0.1',port,username:'DXAudit',auth:'offline',version:'1.21.11',clientSettings:{viewDistance:2}});
let ready=false,ended=false,window=null,opens=0,state=0,items=[],position,title='';const messages=[];
client.on('position',p=>{position={x:p.x,y:p.y,z:p.z};client.write('teleport_confirm',{teleportId:p.teleportId});if(!ready){client.write('player_loaded',{});ready=true;}});
client.on('chunk_batch_finished',()=>client.write('chunk_batch_received',{chunksPerTick:8}));
client.on('open_window',p=>{window=p.windowId;opens++;items=[];title=normalize(plain(clean(p.windowTitle)));emit('OPEN',clean(p.windowTitle));});
client.on('window_items',p=>{if(p.windowId===window){items=p.items;state=p.stateId;}});
client.on('set_slot',p=>{if(p.windowId===window){items[p.slot]=p.item;state=p.stateId;}});
client.on('system_chat',p=>{const text=plain(clean(p.content));messages.push(normalize(text));emit('CHAT',text);});
client.on('error',e=>emit('ERROR',e.message));client.on('end',reason=>{ended=true;emit('END',reason);});
async function wait(predicate,label,timeout=30000){const start=Date.now();while(!predicate()){if(ended||Date.now()-start>timeout)throw Error('Timeout: '+label);await delay(50);}}
async function command(text){emit('COMMAND',text);client.chat(text);await delay(500);}
async function click(slot,navigate=true){const before=opens;assert.ok(window!==null,'window open');client.write('window_click',{windowId:window,stateId:state,slot,mouseButton:0,mode:0,changedSlots:[],cursorItem:null});if(navigate)await wait(()=>opens>before&&items.length>0,'click '+slot);await delay(300);}
async function open(){const before=opens;await command('/edx setup');await wait(()=>opens>before&&items.length>0&&title.includes('setup')&&data.items[items[10]?.itemId]?.name==='red_bed','setup home');}
async function apply(){await click(40);const before=messages.length;await click(40,false);await wait(()=>messages.slice(before).some(t=>t.includes('reviewed settings saved')),'durable wizard success');}
(async()=>{
  await wait(()=>ready&&client.chat,'login',90000);await delay(4000);
  // First-join welcome is delayed. Close it before requesting the asynchronous setup
  // draft; never mistake an unrelated newly opened inventory for the setup screen.
  if(window!==null){client.write('close_window',{windowId:window});window=null;await delay(300);}
  await open();await click(10);assert.equal(data.items[items[20]?.itemId]?.name,'red_bed');
  await click(20);await click(24);await click(48);
  await click(20);const initial=data.items[items[20]?.itemId]?.name;assert.ok(['lime_dye','red_dye'].includes(initial));
  await click(20);const changed=data.items[items[20]?.itemId]?.name;assert.notEqual(changed,initial);
  await click(48);await apply();
  await open();await click(20);assert.equal(data.items[items[20]?.itemId]?.name,changed,'saved appearance value is live');
  await click(20);assert.equal(data.items[items[20]?.itemId]?.name,initial);await click(48);await apply();
  const before=messages.length;await command('/edx doctor');
  await wait(()=>messages.slice(before).some(t=>t.includes('file recovery')&&t.includes('ready')),'recovery diagnostics');
  emit('PASS',{checks:['reviewed-settings-and-spawn-pair','live-configuration-after-commit','appearance-restored','recovery-ready'],position,logPath});
})().catch(error=>{emit('FAIL',{message:error.message,stack:error.stack});process.exitCode=1;}).finally(async()=>{client.end('setup transaction checks complete');await delay(500);log.end();});
