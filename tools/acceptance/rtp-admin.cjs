// Disposable loopback fixtures only. Toggles COUNTDOWN off/on, then tests all RTP worlds.
const path=require('node:path'),fs=require('node:fs'),assert=require('node:assert/strict');
const deps=process.env.EDX_CLIENT_DEPENDENCIES || path.resolve(__dirname,'../../.runtime-tests/client/node_modules');
const mc=require(path.join(deps,'minecraft-protocol')),nbt=require(path.join(deps,'prismarine-nbt')),data=require(path.join(deps,'minecraft-data'))('1.21.11');
const port=Number(process.argv[2]);if(![25579,25580,25583,25584].includes(port))throw Error('Disposable ports only');
const worlds=process.argv[3]?[process.argv[3]]:['overworld','nether','end'];
if(worlds.some(world=>!['overworld','nether','end'].includes(world)))throw Error('Unknown disposable RTP destination');
const logPath=path.join(__dirname,`rtp-admin-${port}-${Date.now()}.jsonl`),log=fs.createWriteStream(logPath);
const client=mc.createClient({host:'127.0.0.1',port,username:'DXAudit',auth:'offline',version:'1.21.11',clientSettings:{viewDistance:2}});
let ready=false,ended=false,window=null,opens=0,state=0,items=[],positions=0,dimensionLoading=true;const messages=[],titles=[];
const clean=x=>{try{return nbt.simplify(x);}catch{return x;}};
const emit=(event,payload)=>{const line=JSON.stringify({at:Date.now(),event,payload},(_,v)=>typeof v==='bigint'?String(v):v);log.write(line+'\n');console.log(line);};
const delay=ms=>new Promise(r=>setTimeout(r,ms));
async function wait(test,label,timeout=90000){const start=Date.now();while(!test()){if(ended||Date.now()-start>timeout)throw Error('Timeout: '+label);await delay(50);}}
client.on('respawn',()=>{dimensionLoading=true;emit('RESPAWN',{});});
client.on('position',p=>{client.write('teleport_confirm',{teleportId:p.teleportId});positions++;if(dimensionLoading){client.write('player_loaded',{});dimensionLoading=false;}ready=true;emit('POSITION',{x:p.x,y:p.y,z:p.z});});
client.on('chunk_batch_finished',()=>client.write('chunk_batch_received',{chunksPerTick:8}));
client.on('system_chat',p=>{const raw=clean(p.content);messages.push(JSON.stringify(raw));emit('CHAT',raw);});
client.on('open_window',p=>{window=p.windowId;opens++;items=[];emit('OPEN',clean(p.windowTitle));});
client.on('window_items',p=>{if(p.windowId===window){items=p.items;state=p.stateId;}});
client.on('set_slot',p=>{if(p.windowId===window){items[p.slot]=p.item;state=p.stateId;}});
client.on('set_title_text',p=>{titles.push({at:Date.now(),text:clean(p.text)});emit('TITLE',clean(p.text));});
client.on('set_title_subtitle',p=>emit('SUBTITLE',clean(p.text)));
client.on('error',e=>emit('ERROR',e.message));
client.on('end',reason=>{ended=true;emit('END',reason);});
let lastKeepAlive=0;
client.on('keep_alive',()=>{const now=Date.now();emit('KEEPALIVE',{gapMilliseconds:lastKeepAlive?now-lastKeepAlive:null});lastKeepAlive=now;});
async function command(text){emit('COMMAND',text);client.chat(text);await delay(750);}
async function close(){if(window!==null)client.write('close_window',{windowId:window});window=null;await delay(200);}
async function click(slot){client.write('window_click',{windowId:window,stateId:state,slot,mouseButton:0,mode:0,changedSlots:[],cursorItem:null});await delay(650);}
const moduleSlot=()=>items.slice(0,54).findIndex(i=>i?.itemCount>0&&JSON.stringify(i).includes('ᴄᴏᴜɴᴛᴅᴏᴡɴ'));
(async()=>{
  await wait(()=>ready&&client.chat,'login');await delay(1800);await close();
  let before=opens;await command('/edx admin');await wait(()=>opens>before&&moduleSlot()>=0,'admin module list');
  const enabledMaterial=data.items[items[moduleSlot()].itemId]?.name;
  if(process.env.EDX_EXPECT_CONFIG_CONFLICT){
    const messageStart=messages.length,review=opens;await click(moduleSlot());
    await wait(()=>opens>review&&items.length>0,'conflicting change review');
    const errorView=opens;await click(30);
    await wait(()=>opens>errorView&&data.items[items[13]?.itemId]?.name==='red_concrete','actionable configuration error view');
    assert.equal(data.items[items[31]?.itemId]?.name,'arrow','error view offers back navigation');
    assert(messages.slice(messageStart).some(m=>m.includes(process.env.EDX_EXPECT_CONFIG_CONFLICT)),'conflicting file is named');
    before=opens;await click(31);await wait(()=>opens>before&&moduleSlot()>=0,'back from error');
    assert.equal(data.items[items[moduleSlot()].itemId]?.name,enabledMaterial,'failed save preserves module state');
    emit('CONFIG_CONFLICT_PASS',{file:process.env.EDX_EXPECT_CONFIG_CONFLICT});await close();
    let start=messages.length;await command('/edx reload preview');
    await wait(()=>messages.slice(start).some(m=>m.includes('/edx reload confirm')),'review disk edits');
    start=messages.length;await command('/edx reload confirm');
    await wait(()=>messages.slice(start).some(m=>m.includes('ʀᴇʟᴏᴀᴅᴇᴅ')||m.includes('reloaded')),'apply reviewed disk edits');
    before=opens;await command('/edx admin');await wait(()=>opens>before&&moduleSlot()>=0,'admin after reviewed reload');
  }
  for(const enabled of [false,true]){
    const original=opens;await click(moduleSlot());await wait(()=>opens>original&&items.length>0,'module review');
    before=opens;await click(30);await wait(()=>opens>before&&moduleSlot()>=0,'module apply');
    const actual=data.items[items[moduleSlot()].itemId]?.name;
    assert.equal(actual,enabled?enabledMaterial:'red_dye');
    emit('MODULE_APPLIED',{enabled,material:actual});
  }
  await close();
  const failures=[];
  for(const world of worlds){
    before=positions;const started=Date.now(),messageStart=messages.length,titleStart=titles.length;await command('/rtp '+world);
    const rejected=()=>messages.slice(messageStart).some(m=>m.includes('ɴᴏ sᴀғᴇ')||m.includes('ᴛɪᴍᴇᴅ ᴏᴜᴛ')||m.includes('No safe'));
    await wait(()=>positions>before||rejected(),'RTP '+world,120000);
    if(positions>before){
      if(process.env.EDX_EXPECT_COUNTDOWN==='5'){
        const plain=v=>Array.isArray(v)?v.map(plain).join(''):v&&typeof v==='object'?(v.text||v['']||'')+plain(v.extra):'';
        const shown=titles.slice(titleStart);assert.deepEqual(shown.map(v=>plain(v.text).match(/([1-5])$/)?.[1]),['5','4','3','2','1']);
        assert.ok(Date.now()-shown[0].at>=4500,'Five-second title warm-up must precede movement');
        emit('COUNTDOWN_PASS',{world,seconds:5});
      }
      const arrivalMilliseconds=Date.now()-started;
      // A position packet alone must not hide a disconnect while destination chunks load.
      for(let settle=0;settle<100;settle++){await delay(100);assert.ok(!ended,'Client disconnected while destination settled');}
      emit('RTP_PASS',{world,milliseconds:arrivalMilliseconds,connectedAfterArrivalMilliseconds:10000});
    }
    else {failures.push(world);emit('RTP_REJECTED',{world,milliseconds:Date.now()-started});}
    await delay(1500);
  }
  assert.deepEqual(failures,[],'RTP destination failures');
  emit('PASS',{checks:['admin-disable-enable',...worlds.map(world=>'rtp-'+world)],logPath});
})().catch(e=>{emit('FAIL',{message:e.message,stack:e.stack});process.exitCode=1;}).finally(async()=>{client.end('RTP/admin checks complete');await delay(500);log.end();});
