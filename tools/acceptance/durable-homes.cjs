// Disposable local fixtures only. Uses the already-OP DXAudit account; never grants permissions.
// Checks the on-disk YAML immediately after each server confirmation, plus reviewed GUI paths.
const path=require('node:path'),fs=require('node:fs'),assert=require('node:assert/strict');
const deps=process.env.EDX_CLIENT_DEPENDENCIES;if(!deps)throw Error('Set EDX_CLIENT_DEPENDENCIES');
const mc=require(path.join(deps,'minecraft-protocol')),nbt=require(path.join(deps,'prismarine-nbt'));
const data=require(path.join(deps,'minecraft-data'))('1.21.11');
const port=Number(process.argv[2]),fixtures={25579:'paper',25580:'folia'};
if(!fixtures[port])throw Error('Disposable Paper/Folia ports only');
const root=path.resolve(process.env.EDX_NATIVE_FIXTURES||'C:/Users/ZenBook/.codex/tmp/edx-native-20260915');
if(path.basename(root)!=='edx-native-20260915')throw Error('Unexpected fixture root');
const locations=path.join(root,fixtures[port],'plugins/EssentialsDX/data/locations.yml');
const logPath=path.join(__dirname,`durable-homes-${port}-${Date.now()}.jsonl`),log=fs.createWriteStream(logPath);
const emit=(event,payload)=>{const line=JSON.stringify({at:Date.now(),event,payload});log.write(line+'\n');console.log(line);};
const delay=ms=>new Promise(r=>setTimeout(r,ms));
const plain=x=>typeof x==='string'?x:Array.isArray(x)?x.map(plain).join(''):x&&typeof x==='object'?(x.text||x['']||'')+plain(x.extra||[]):'';
const caps='ᴀʙᴄᴅᴇꜰɢʜɪᴊᴋʟᴍɴᴏᴘǫʀꜱᴛᴜᴠᴡxʏᴢ',abc='abcdefghijklmnopqrstuvwxyz';
const normalize=t=>t.toLowerCase().replace(/[ᴀʙᴄᴅᴇꜰɢʜɪᴊᴋʟᴍɴᴏᴘǫʀꜱᴛᴜᴠᴡʏᴢ]/g,c=>abc[caps.indexOf(c)]).replace(/ғ/g,'f');
const clean=x=>{try{return nbt.simplify(x);}catch{return x;}};
const client=mc.createClient({host:'127.0.0.1',port,username:'DXAudit',auth:'offline',version:'1.21.11',clientSettings:{viewDistance:2}});
let ready=false,ended=false,window=null,opens=0,state=0,items=[];const messages=[];
client.on('position',p=>{client.write('teleport_confirm',{teleportId:p.teleportId});if(!ready)client.write('player_loaded',{});ready=true;});
client.on('chunk_batch_finished',()=>client.write('chunk_batch_received',{chunksPerTick:8}));
client.on('system_chat',p=>{const text=normalize(plain(clean(p.content)));messages.push(text);emit('CHAT',text);});
client.on('open_window',p=>{window=p.windowId;opens++;items=[];emit('OPEN',plain(clean(p.windowTitle)));});
client.on('window_items',p=>{if(p.windowId===window){items=p.items;state=p.stateId;}});
client.on('set_slot',p=>{if(p.windowId===window){items[p.slot]=p.item;state=p.stateId;}});
client.on('error',e=>emit('ERROR',e.message));client.on('end',reason=>{ended=true;emit('END',reason);});
async function wait(test,label){const started=Date.now();while(!test()){if(ended||Date.now()-started>45000)throw Error('Timeout: '+label);await delay(25);}}
async function command(text,predicate){const start=messages.length;emit('COMMAND',text);client.chat(text);if(predicate)await wait(()=>messages.slice(start).some(predicate),text);else await delay(500);}
async function click(slot,repeat=1){assert.notEqual(window,null);for(let n=0;n<repeat;n++)client.write('window_click',{windowId:window,stateId:state,slot,mouseButton:0,mode:0,changedSlots:[],cursorItem:null});await delay(200);}
const persisted=name=>new RegExp('^    '+name+':','m').test(fs.readFileSync(locations,'utf8'));
const namedSlot=name=>items.slice(0,36).findIndex(i=>i?.itemCount>0&&JSON.stringify(i).includes(name)&&data.items[i.itemId]?.name.endsWith('_bed'));
async function dashboard(){const before=opens;await command('/homes');await wait(()=>opens>before&&items.length>0,'homes dashboard');}
(async()=>{
  await wait(()=>ready&&client.chat,'login');await delay(2500);
  assert.ok(!persisted('edx_durable_base')&&!persisted('edx_durable_new'),'Fixture names must be unused');
  await command('/home set edx_durable_base',t=>t.includes('home edx_durable_base saved'));
  assert.ok(persisted('edx_durable_base'),'Save confirmation preceded disk visibility');
  let before=opens;await command('/home rename edx_durable_base edx_durable_new');await wait(()=>opens>before&&items.length>0,'rename review');
  let start=messages.length;await click(15,5);await wait(()=>messages.slice(start).some(t=>t.includes('home renamed to edx_durable_new')),'rename committed');
  assert.ok(!persisted('edx_durable_base')&&persisted('edx_durable_new'));await delay(700);
  assert.equal(messages.slice(start).filter(t=>t.includes('home renamed to edx_durable_new')).length,1,'Rapid confirmation repeated mutation');
  await dashboard();await wait(()=>namedSlot('edx_durable_new')>=0,'renamed bed');
  before=opens;await click(namedSlot('edx_durable_new')+9);await wait(()=>opens>before&&items.length>0,'delete review');
  before=opens;await click(11);await wait(()=>opens>before&&namedSlot('edx_durable_new')>=0,'cancel returns dashboard');
  assert.ok(persisted('edx_durable_new'),'Cancel deleted the home');
  before=opens;await click(namedSlot('edx_durable_new')+9);await wait(()=>opens>before&&items.length>0,'second delete review');
  start=messages.length;await click(15,5);await wait(()=>messages.slice(start).some(t=>t.includes('home edx_durable_new deleted')),'delete committed');
  assert.ok(!persisted('edx_durable_new'));await delay(700);
  await dashboard();const create=items.slice(0,36).findIndex(i=>i?.itemCount>0&&data.items[i.itemId]?.name==='lime_dye');assert.ok(create>=0);
  before=opens;await click(create);await wait(()=>opens>before&&items.length>0,'create review');
  start=messages.length;await click(15,5);await wait(()=>messages.slice(start).some(t=>/home home\d+ saved/.test(t)),'GUI create committed');
  const name=messages.slice(start).map(t=>t.match(/home (home\d+) saved/)).find(Boolean)[1];assert.ok(persisted(name));await delay(700);
  await command('/home remove '+name,t=>t.includes('home '+name+' deleted'));assert.ok(!persisted(name));
  emit('PASS',{checks:['command-save-on-disk-before-confirmation','reviewed-rename','rapid-clicks-once','delete-cancel','reviewed-delete','GUI-create','command-delete'],logPath});
})().catch(e=>{emit('FAIL',{message:e.message,stack:e.stack});process.exitCode=1;}).finally(async()=>{if(!ended)client.end('durable home checks finished');await delay(500);log.end();});
