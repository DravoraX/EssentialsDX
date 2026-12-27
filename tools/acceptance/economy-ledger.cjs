// Disposable fixtures only. DXRegion2/3 must be OP with 1000.00 each.
// Clears DXRegion2's TEST inventory, sells four diamonds, transfers exact
// decimals both ways, then removes the sale proceeds to restore fixture balances.
// EDX_PREPARE_TEST_BALANCES=1000 explicitly seeds these two disposable accounts.
const path=require('node:path'),fs=require('node:fs'),assert=require('node:assert/strict');
const deps=process.env.EDX_CLIENT_DEPENDENCIES;
if(!deps)throw Error('Set EDX_CLIENT_DEPENDENCIES to the disposable client modules.');
const mc=require(path.join(deps,'minecraft-protocol')),nbt=require(path.join(deps,'prismarine-nbt'));
const data=require(path.join(deps,'minecraft-data'))('1.21.11');
const port=Number(process.argv[2]);if(![25579,25580,25583,25584].includes(port))throw Error('Disposable loopback ports only.');
const logPath=path.join(__dirname,`economy-ledger-${port}-${Date.now()}.jsonl`),log=fs.createWriteStream(logPath);
const emit=(event,payload)=>{const line=JSON.stringify({at:Date.now(),event,payload});log.write(line+'\n');console.log(line);};
const delay=ms=>new Promise(resolve=>setTimeout(resolve,ms));
const flatten=x=>typeof x==='string'?x:Array.isArray(x)?x.map(flatten).join(''):x&&typeof x==='object'?(x.text||x['']||'')+flatten(x.extra||[])+(x.translate||''):'';
const caps='ᴀʙᴄᴅᴇꜰɢʜɪᴊᴋʟᴍɴᴏᴘǫʀsᴛᴜᴠᴡxʏᴢ';
const fold=x=>flatten(x).replace(/[ᴀʙᴄᴅᴇꜰғɢʜɪᴊᴋʟᴍɴᴏᴘǫʀᴛᴜᴠᴡʏᴢ]/g,c=>c==='ғ'?'f':String.fromCharCode(97+caps.indexOf(c))).toLowerCase();
function bot(username){
  const client=mc.createClient({host:'127.0.0.1',port,username,auth:'offline',version:'1.21.11',clientSettings:{viewDistance:2}});
  const state={client,ready:false,ended:false,messages:[],items:[],window:null};
  client.on('position',p=>{client.write('teleport_confirm',{teleportId:p.teleportId});if(!state.ready){client.write('player_loaded',{});state.ready=true;}});
  client.on('chunk_batch_finished',()=>client.write('chunk_batch_received',{chunksPerTick:8}));
  client.on('open_window',p=>{state.window=p.windowId;emit('OPEN',{username,window:p.windowId});});
  client.on('window_items',p=>{if(p.windowId===0){state.items=p.items;emit('INVENTORY',{username,handCount:p.items[36]?.itemCount||0});}});
  client.on('set_slot',p=>{if(p.windowId===0){state.items[p.slot]=p.item;emit('SLOT',{username,slot:p.slot,count:p.item?.itemCount||0});}});
  // Modern vanilla sends direct PlayerInventory slots separately from container slots.
  // Player hotbar 0..8 maps to the player container's 36..44; storage 9..35 is unchanged.
  client.on('set_player_inventory',p=>{
    if(p.slotId>=0&&p.slotId<36)state.items[p.slotId<9?p.slotId+36:p.slotId]=p.contents;
    emit('PLAYER_SLOT',{username,slot:p.slotId,count:p.contents?.itemCount||0});
  });
  client.on('system_chat',p=>{let raw;try{raw=nbt.simplify(p.content);}catch{raw=p.content;}const text=fold(raw);state.messages.push(text);emit('MESSAGE',{username,text});});
  client.on('error',e=>emit('ERROR',{username,message:e.message}));
  client.on('end',reason=>{state.ended=true;emit('END',{username,reason});});return state;
}
const seller=bot('DXRegion2');let recipient;
async function wait(predicate,label,ms=30000){const start=Date.now();while(!predicate()){if(Date.now()-start>ms)throw Error('Timeout: '+label);await delay(50);}}
async function command(state,text,test){const from=state.messages.length;emit('COMMAND',{username:state.client.username,text});state.client.chat(text);await wait(()=>state.messages.slice(from).some(test),text);await delay(650);return state.messages.slice(from).join('\n');}
async function balance(state,amount){const text=await command(state,'/balance',t=>t.includes("'s balance:"));assert.ok(text.includes('$'+amount),text);}
(async()=>{
  await wait(()=>seller.ready&&seller.client.chat,'seller login',90000);await delay(4500);recipient=bot('DXRegion3');
  await wait(()=>recipient.ready&&recipient.client.chat,'recipient login',90000);await delay(2000);
  for(const account of [seller,recipient])if(account.window!==null){
    account.client.write('close_window',{windowId:account.window});account.window=null;
  }
  await delay(250);
  if(process.env.EDX_PREPARE_TEST_BALANCES==='1000'){
    await command(seller,'/eco set DXRegion2 1000',t=>t.includes('completed')&&t.includes('1000.00'));
    await command(recipient,'/eco set DXRegion3 1000',t=>t.includes('completed')&&t.includes('1000.00'));
    emit('FIXTURE_SEEDED',{accounts:['DXRegion2','DXRegion3'],balance:'1000.00'});
  }
  await balance(seller,'1000.00');await balance(recipient,'1000.00');
  seller.client.write('held_item_slot',{slotId:0});await delay(250);
  await command(seller,'/clear',t=>t.includes('confirm'));
  await command(seller,'/clearinventory DXRegion2 confirm',t=>t.includes('inventory cleared'));
  seller.client.chat('/give DXRegion2 diamond 4');
  await wait(()=>seller.items[36]?.itemId===data.itemsByName.diamond.id&&seller.items[36]?.itemCount===4,'four test diamonds');
  const from=seller.messages.length;
  seller.client.chat('/sell hand');seller.client.chat('/sell hand');
  await wait(()=>seller.messages.slice(from).some(t=>t.includes('sold')&&t.includes('400.00')),'one durable sale');
  await delay(1000);assert.equal(seller.messages.slice(from).filter(t=>t.includes('sold')&&t.includes('400.00')).length,1);
  await wait(()=>!seller.items[36]?.itemCount,'sold items removed');await balance(seller,'1400.00');
  await command(seller,'/pay DXRegion3 123.45',t=>t.includes('paid')&&t.includes('123.45'));
  await balance(seller,'1276.55');await balance(recipient,'1123.45');
  await command(recipient,'/pay DXRegion2 123.45',t=>t.includes('paid')&&t.includes('123.45'));
  await balance(seller,'1400.00');await balance(recipient,'1000.00');
  await command(seller,'/eco take DXRegion2 400',t=>t.includes('completed')&&t.includes('1000.00'));
  await balance(seller,'1000.00');
  emit('PASS',{checks:['native-sale-checkpoint','rapid-sale-no-double-credit','exact-decimal-payment-both-directions','fixture-balances-restored'],logPath});
})().catch(e=>{emit('FAIL',{message:e.message,stack:e.stack});process.exitCode=1;}).finally(async()=>{
  seller.client.end('economy acceptance finished');recipient?.client.end('economy acceptance finished');await delay(750);log.end();
});
