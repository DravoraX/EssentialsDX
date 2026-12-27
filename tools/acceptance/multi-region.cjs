// Loopback-only reproducible functional soak. No production credentials or server control.
// Run: node multi-region.cjs 25580 300
// Wait for ALL_READY, then place/grant the four DXRegion0..3 bots using the fixture console.
// Enter "start" only after separate-region positions are confirmed. Results are not a benchmark.
// EDX_CROSS_PLAYER_HEAL=1 sends each heal to the next region's player instead of self.
const path = require('node:path');
const dependencies = process.env.EDX_CLIENT_DEPENDENCIES || path.resolve(__dirname, '../../.runtime-tests/client/node_modules');
const mc = require(path.join(dependencies, 'minecraft-protocol'));
const nbt = require(path.join(dependencies, 'prismarine-nbt'));
const fs = require('node:fs');
const readline = require('node:readline');
const port = Number(process.argv[2] || 25580);
if (![25579, 25580].includes(port)) throw Error('Only dedicated loopback fixture ports are supported');
const seconds = Math.max(30, Math.min(600, Number(process.argv[3] || 300)));
const log = fs.createWriteStream(`soak-${port}-${Date.now()}.jsonl`);
const states = []; let running = false, finishing = false, failed = false, rounds = 0, timer;
function emit(event, payload) { const line = JSON.stringify({at:Date.now(),event,payload}, (_, v) => typeof v === 'bigint' ? String(v) : v); log.write(line+'\n'); if(!['MESSAGE','SENT'].includes(event)) console.log(line); }
function clean(value) { try { return nbt.simplify(value); } catch { return value; } }
function plain(value) { return typeof value === 'string' ? value : Array.isArray(value) ? value.map(plain).join('')
  : value && typeof value === 'object' ? (value.text || value[''] || value.translate || '') + plain(value.extra) : ''; }
const caps='ᴀʙᴄᴅᴇꜰɢʜɪᴊᴋʟᴍɴᴏᴘǫʀsᴛᴜᴠᴡxʏᴢ';
function folded(value) { return plain(value).replace(/[ᴀʙᴄᴅᴇꜰғɢʜɪᴊᴋʟᴍɴᴏᴘǫʀᴛᴜᴠᴡʏᴢ]/g,c=>c==='ғ'?'f':String.fromCharCode(97+caps.indexOf(c))).toLowerCase(); }
for (let i=0;i<4;i++) {
  const state = {name:`DXRegion${i}`,ready:false,position:null,messages:0,commands:0,expected:{balance:0,pay:0,heal:0},ack:{balance:0,pay:0,heal:0}}; states.push(state);
  setTimeout(() => {
  const client = mc.createClient({host:'127.0.0.1',port,username:state.name,auth:'offline',version:'1.21.11',clientSettings:{viewDistance:2}});
  state.client=client;
  client.on('position', p => { client.write('teleport_confirm',{teleportId:p.teleportId}); client.write('player_loaded',{}); state.position={x:p.x,y:p.y,z:p.z}; if(!state.ready) {state.ready=true;emit('READY',state.name);if(states.length===4&&states.every(s=>s.ready))emit('ALL_READY',states.map(s=>s.name));} emit('POSITION',{name:state.name,...state.position}); });
  client.on('chunk_batch_finished',()=>client.write('chunk_batch_received',{chunksPerTick:8}));
  client.on('system_chat',p=>{state.messages++;const text=folded(clean(p.content)); if(running) {
    if(text.includes(state.name.toLowerCase()+"'s balance:"))state.ack.balance++;
    if(text.includes('paid ') && text.includes(' to '))state.ack.pay++;
    const healed=process.env.EDX_CROSS_PLAYER_HEAL==='1'?`DXRegion${(i+1)%4}`:state.name;
    if(text.includes(healed.toLowerCase()+' was healed.'))state.ack.heal++;
  } emit('MESSAGE',{name:state.name,text:clean(p.content)});});
  client.on('open_window',p=>client.write('close_window',{windowId:p.windowId}));
  client.on('error',e=>{failed=true;emit('ERROR',{name:state.name,error:e.message});});
  client.on('end',reason=>{state.ready=false;if(!finishing)failed=true;emit('END',{name:state.name,reason});});
  }, i*5000); // Respect the fixture's per-address login throttle.
}
function finish() { if(finishing)return; finishing=true;clearInterval(timer);
  // Allow replies to the last round to settle before asserting acknowledgements.
  setTimeout(()=>{ const pass=running && !failed && states.every(s=>s.ready && Object.keys(s.expected).every(k=>s.expected[k]>0 && s.ack[k]===s.expected[k]));
    emit('RESULT',{pass,rounds,seconds,players:states.map(({name,position,commands,messages,ready,expected,ack})=>({name,position,commands,messages,ready,expected,ack}))});
    states.forEach(s=>s.client?.end('soak complete'));setTimeout(()=>log.end(()=>process.exit(pass?0:1)),500);
  },1000);
}
readline.createInterface({input:process.stdin}).on('line',line=>{
  if(line==='quit')return finish();
  if(line!=='start'||running)return;
  if(!states.every(s=>s.ready))return emit('REFUSED','All bots must be ready');
  if(states.some((s,i)=>states.slice(i+1).some(o=>Math.hypot(s.position.x-o.position.x,s.position.z-o.position.z)<512)))return emit('REFUSED','Place bots at least 512 blocks apart first');
  running=true; const started=Date.now(); emit('START',states.map(s=>({name:s.name,position:s.position})));
  timer=setInterval(()=>{
    if(Date.now()-started>=seconds*1000)return finish();
    for(let i=0;i<states.length;i++)if(states[i].ready){
      const s=states[i]; const command=rounds%3===0?'/balance':rounds%3===1?`/pay DXRegion${(i+1)%4} 1`:
        process.env.EDX_CROSS_PLAYER_HEAL==='1'?`/heal DXRegion${(i+1)%4}`:'/heal';
      s.expected[['balance','pay','heal'][rounds%3]]++;s.client.chat(command);s.commands++;emit('SENT',{name:s.name,command});
    }
    rounds++;
  },2000);
});
