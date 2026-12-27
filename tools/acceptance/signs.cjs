// Disposable loopback fixture only. Places a stone support/sign near DXAudit,
// temporarily changes that TEST account's sign-use permission, then restores it.
const path = require('node:path');
const fs = require('node:fs');
const assert = require('node:assert/strict');
const root = path.resolve(__dirname, '../../.runtime-tests/client/node_modules');
const mc = require(path.join(root, 'minecraft-protocol'));
const nbt = require(path.join(root, 'prismarine-nbt'));
const data = require(path.join(root, 'minecraft-data'))('1.21.11');
const port = Number(process.argv[2] || 25580);
if (![25579,25580].includes(port)) throw Error('Only isolated fixture ports are allowed.');
const existing = process.argv[3] ? JSON.parse(process.argv[3]) : null;
if(existing && !['x','y','z'].every(key=>Number.isSafeInteger(existing[key]))) throw Error('Existing sign needs integer x/y/z.');
const logPath = path.join(__dirname, `signs-${port}-${Date.now()}.jsonl`);
const log = fs.createWriteStream(logPath);
const client = mc.createClient({host:'127.0.0.1',port,username:'DXAudit',auth:'offline',version:'1.21.11',clientSettings:{viewDistance:2}});
let position, sign, closed=false, sequence=0, changedPermission=false;
const messages=[];
const delay=ms=>new Promise(resolve=>setTimeout(resolve,ms));
const emit=(event,payload)=>{const line=JSON.stringify({time:Date.now(),event,payload},(_,v)=>typeof v==='bigint'?String(v):v);log.write(line+'\n');console.log(line);};
const clean=x=>{try{return nbt.simplify(x);}catch{return x;}};
const wait=async(test,label)=>{const started=Date.now();while(!test()){if(closed||Date.now()-started>12000)throw Error('Timeout: '+label);await delay(40);}};
client.on('position',p=>{client.write('teleport_confirm',{teleportId:p.teleportId});if(!position)client.write('player_loaded',{});position={x:p.x,y:p.y,z:p.z};emit('POSITION',position);});
client.on('chunk_batch_finished',()=>client.write('chunk_batch_received',{chunksPerTick:8}));
client.on('open_sign_entity',p=>{sign=p;emit('EDITOR',p);});
client.on('tile_entity_data',p=>{if(sign&&JSON.stringify(p.location)===JSON.stringify(sign.location))emit('SIGN_DATA',clean(p.nbtData));});
client.on('system_chat',p=>{messages.push(clean(p.content));emit('MESSAGE',clean(p.content));});
client.on('error',e=>emit('ERROR',e.message));
client.on('kick_disconnect',p=>emit('KICK',clean(p)));
client.on('end',r=>{closed=true;emit('END',r);log.end();});
const command=async text=>{emit('COMMAND',text);client.chat(text);await delay(1000);};
const creative=async name=>{client.write('held_item_slot',{slotId:0});client.write('set_creative_slot',{slot:36,item:{itemCount:1,itemId:data.itemsByName[name].id,addedComponentCount:0,removedComponentCount:0,components:[],removeComponents:[]}});await delay(300);};
const use=async(location,direction)=>{client.write('block_place',{hand:0,location,direction,cursorX:0.5,cursorY:direction===1?1:0.5,cursorZ:0.5,insideBlock:false,worldBorderHit:false,sequence:sequence++});await delay(1200);};
const containsSince=(offset,text)=>messages.slice(offset).some(message=>JSON.stringify(message).includes(text));
(async()=>{
  await wait(()=>position&&client.chat,'login');await delay(1500);
  await command('/minecraft:gamemode creative');
  if(existing) {
    assert(Math.hypot(existing.x-position.x,existing.z-position.z)<4,'existing sign must be within native interaction range');
    sign={location:existing,isFrontText:true};
  } else {
    const ground={x:Math.floor(position.x),y:Math.floor(position.y)-1,z:Math.floor(position.z)};
    const support={...ground,x:ground.x+1};
    emit('FIXTURE_BLOCKS',{ground,support});
    await creative('stone');await use(ground,5);
    await creative('oak_sign');await use(support,1);
    await wait(()=>sign,'native sign editor');
    client.write('update_sign',{location:sign.location,isFrontText:sign.isFrontText,text1:'[edx]',text2:'balance',text3:'',text4:''});
    await delay(1800);
  }
  client.write('set_creative_slot',{slot:36,item:{itemCount:0}});await delay(200);
  let offset=messages.length;await use(sign.location,1);
  // Small-caps static text is expected, but the dynamic account name survives.
  assert(containsSince(offset,'DXAudit'),'marked sign must execute player balance');
  changedPermission=true;
  await command('/lp user DXAudit permission set essentialsdx.signs.use.balance false');
  offset=messages.length;await use(sign.location,1);
  assert(!containsSince(offset,'DXAudit'),'revoked sign permission must not execute balance');
  assert(messages.length>offset,'denied action must give feedback');
  await command('/lp user DXAudit permission unset essentialsdx.signs.use.balance');changedPermission=false;
  offset=messages.length;await use(sign.location,1);
  assert(containsSince(offset,'DXAudit'),'restored permission must execute balance');
  emit('PASS',{checks:[...(existing?['restart-marker-persistence']:['native-sign-create','region-marker-commit']),'balance-click','permission-denial','permission-restoration'],location:sign.location,logPath});
  client.end('sign acceptance complete');
})().catch(async error=>{
  emit('FAIL',{message:error.message,stack:error.stack});
  if(changedPermission&&!closed)await command('/lp user DXAudit permission unset essentialsdx.signs.use.balance');
  client.end('sign acceptance failed');process.exitCode=1;
});
