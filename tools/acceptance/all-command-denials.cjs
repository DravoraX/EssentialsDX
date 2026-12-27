// Non-OP denial coverage only. Fixed loopback fixtures; never grants permissions or tries live servers.
// This does NOT test every command's success path, arguments, GUI or failure recovery.
const fs=require('node:fs'),path=require('node:path'),assert=require('node:assert/strict');
const port=Number(process.argv[2]);if(![25579,25580,25583,25584].includes(port))throw Error('Fixed disposable ports only');
const deps=process.env.EDX_CLIENT_DEPENDENCIES;if(!deps)throw Error('Set EDX_CLIENT_DEPENDENCIES');
const mc=require(path.join(deps,'minecraft-protocol')),nbt=require(path.join(deps,'prismarine-nbt'));
const plugin=fs.readFileSync(path.resolve(__dirname,'../../src/main/resources/plugin.yml'),'utf8').split('commands:\n')[1]?.split('\npermissions:')[0];
// Handle either LF/CRLF source files without pretending aliases are independent capabilities.
const block=plugin||fs.readFileSync(path.resolve(__dirname,'../../src/main/resources/plugin.yml'),'utf8').replace(/\r/g,'').split('commands:\n')[1].split('\npermissions:')[0];
const canonical=[],aliases=[];for(const line of block.split(/\r?\n/)){const command=line.match(/^  ([a-z0-9]+):\s*$/);if(command)canonical.push(command[1]);const alias=line.match(/^    aliases:\s*\[([^\]]*)\]/);if(alias)aliases.push(...alias[1].split(',').map(s=>s.trim().replace(/^['"]|['"]$/g,'')).filter(Boolean));}
assert.equal(canonical.length,117,'This matrix targets the frozen 0.2.10 descriptor');
const labels=[...new Set([...canonical,...aliases])];const commands=[...new Set([...labels.map(l=>'/essentialsdx:'+l),...labels.map(l=>'/'+l)])];
const folder=path.resolve(__dirname,'../../private/acceptance-20261009-gates/native');fs.mkdirSync(folder,{recursive:true});
const log=fs.createWriteStream(path.join(folder,`all-command-denials-${port}-${Date.now()}.jsonl`),{flags:'wx'});
const emit=(event,value)=>{const line=JSON.stringify({at:Date.now(),event,value});log.write(line+'\n');if(event!=='DENIED')console.log(line);};
const delay=ms=>new Promise(r=>setTimeout(r,ms));
const plain=x=>typeof x==='string'?x:Array.isArray(x)?x.map(plain).join(''):x&&typeof x==='object'?(x.text||x['']||x.translate||'')+plain(x.extra||[]):'';
const c=mc.createClient({host:'127.0.0.1',port,username:'DXNoPerm',auth:'offline',version:'1.21.11',clientSettings:{viewDistance:2}});
let ready=false,ended=false,opens=0,health=null,matrixStarted=false;const messages=[];
c.on('update_health',p=>{health=p.health;if(p.health<=0&&!matrixStarted){emit('FIXTURE_RESPAWN_REQUEST',port);c.write('client_command',{payload:0});}});
c.on('position',p=>{c.write('teleport_confirm',{teleportId:p.teleportId});if(!ready)c.write('player_loaded',{});ready=true;});
c.on('chunk_batch_finished',()=>c.write('chunk_batch_received',{chunksPerTick:8}));c.on('open_window',()=>opens++);
c.on('system_chat',p=>{let raw;try{raw=nbt.simplify(p.content);}catch{raw=p.content;}messages.push(plain(raw).toLowerCase());});
c.on('error',e=>emit('ERROR',e.message));c.on('end',r=>{ended=true;emit('END',r);});
async function wait(predicate,label){const start=Date.now();while(!predicate()){if(ended||Date.now()-start>30000)throw Error('Timeout/disconnect: '+label);await delay(25);}}
(async()=>{
 await wait(()=>ready&&health>0,'living fixture login');await delay(1500);matrixStarted=true;let completed=0;
 for(const command of commands){assert(health>0,'Living fixture required for every request');const start=messages.length;c.chat(command);await wait(()=>messages.slice(start).some(t=>t.includes('unknown')||t.includes('permission')||t.includes('commands.generic.unknown')),command);
  assert.equal(opens,0,'No unauthorized GUI opened');emit('DENIED',{command,response:messages.slice(start)});completed++;
  if(completed%50===0)emit('PROGRESS',{completed,total:commands.length});await delay(1200);
 }
 assert(health>0,'Fixture remained alive');emit('PASS',{port,canonical:canonical.length,uniqueAliases:labels.length-canonical.length,requests:completed,checks:['non-op-canonical-denials','alias-and-namespaced-denials','no-unauthorized-GUI','living-fixture'],scope:'denial only, not all success/failure flows'});
})().catch(e=>{emit('FAIL',{message:e.message,stack:e.stack});process.exitCode=1;}).finally(async()=>{if(!ended)c.end('denial matrix complete');await delay(300);log.end();});
