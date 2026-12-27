// Fresh, local-only fixtures. Does not modify the older acceptance servers/data.
const fs=require('node:fs'),path=require('node:path'),net=require('node:net'),crypto=require('node:crypto'),assert=require('node:assert/strict'),{spawn}=require('node:child_process');
const repo=path.resolve(__dirname,'../..'),base='C:/Users/ZenBook/.codex/tmp/edx-visual-20261016',source='C:/Users/ZenBook/.codex/tmp/edx-native-20260915';
const jar=process.argv[2],cachedTerrain=process.argv.includes('--cached-terrain'),platforms=process.argv.slice(3).filter(p=>p!=='--cached-terrain');assert(jar&&fs.existsSync(jar));assert(platforms.length&&platforms.every(p=>['paper','folia','purpur','spigot'].includes(p)));
const sha=crypto.createHash('sha256').update(fs.readFileSync(jar)).digest('hex'),folder=path.join(repo,'private/acceptance-20261016-visual-revamp');fs.mkdirSync(folder,{recursive:true});
const ports={paper:25586,folia:25587,purpur:25588,spigot:25589},java='C:/Users/ZenBook/.codex/tmp/edx-jdk21-20260911/runtime/jdk21.0.12_9/bin/java.exe';
const sleep=ms=>new Promise(r=>setTimeout(r,ms)),emit=(event,value)=>console.log(JSON.stringify({event,value,at:Date.now()}));
async function stopped(port){await new Promise((resolve,reject)=>{const socket=net.connect({host:'127.0.0.1',port});socket.once('connect',()=>{socket.destroy();reject(Error('Unexpected listener '+port));});socket.once('error',e=>e.code==='ECONNREFUSED'?resolve():reject(e));});}
async function wait(test,label,ms=300000){const start=Date.now();while(!test()){assert(Date.now()-start<ms,'Timeout '+label);await sleep(150);}}
(async()=>{for(const platform of platforms){
  const port=ports[platform],run=Date.now(),root=path.join(base,platform+'-'+run);await stopped(port);
  assert(!fs.existsSync(root),'Fresh fixture exists: inspect it, never reset evidence automatically');fs.mkdirSync(path.join(root,'plugins'),{recursive:true});
  let terrainSource;
  if(cachedTerrain){const prior=fs.readdirSync(folder).filter(n=>n.startsWith(platform+'-result-')&&n.endsWith('.json')).sort().reverse().map(n=>JSON.parse(fs.readFileSync(path.join(folder,n),'utf8'))).find(r=>r.root&&r.exitCode===0&&r.root.replaceAll('\\','/').startsWith(base+'/'));
    terrainSource=prior?.root;}
  const binaries=terrainSource||path.join(source,platform);
  for(const file of ['server.jar','cache','libraries','versions','.cache']){const from=path.join(binaries,file);if(fs.existsSync(from))fs.cpSync(from,path.join(root,file),{recursive:true,errorOnExist:true,force:false});}
  if(platform==='folia')fs.cpSync(path.join(binaries,'config'),path.join(root,'config'),{recursive:true,errorOnExist:true,force:false});
  if(terrainSource)for(const world of ['world','world_nether','world_the_end'])fs.cpSync(path.join(terrainSource,world),path.join(root,world),{recursive:true,errorOnExist:true,force:false,filter:from=>!['playerdata','stats','advancements'].includes(path.basename(from))});
  fs.copyFileSync(jar,path.join(root,'plugins/EssentialsDX-0.3.0.jar'),fs.constants.COPYFILE_EXCL);
  if(process.env.EDX_VISUAL_OBSERVER){assert(fs.existsSync(process.env.EDX_VISUAL_OBSERVER));fs.copyFileSync(process.env.EDX_VISUAL_OBSERVER,path.join(root,'plugins/NativeVisualAudit.jar'),fs.constants.COPYFILE_EXCL);}
  fs.writeFileSync(path.join(root,'server.properties'),['server-ip=127.0.0.1','server-port='+port,'online-mode=false','enforce-secure-profile=false','max-players=6','view-distance=2','simulation-distance=2','spawn-protection=0','difficulty=peaceful','allow-flight=true','level-type=minecraft:flat','generate-structures=false','generator-settings={"layers":[{"block":"minecraft:bedrock","height":1},{"block":"minecraft:dirt","height":2},{"block":"minecraft:grass_block","height":1}],"biome":"minecraft:plains"}','motd=EssentialsDX disposable visual regression'].join('\n')+'\n',{flag:'wx'});
  fs.writeFileSync(path.join(root,'eula.txt'),'# User accepted EULA for disposable local test servers.\neula=true\n',{flag:'wx'});
  fs.writeFileSync(path.join(root,'ops.json'),JSON.stringify([{uuid:'80a81c62-b964-31eb-815b-a016c58cb9b2',name:'DXAudit',level:4,bypassesPlayerLimit:false},{uuid:'350f43d8-fbab-30ea-bc53-56ce4e1a1338',name:'DXRegion2',level:4,bypassesPlayerLimit:false}]),{flag:'wx'});
  const log=fs.createWriteStream(path.join(folder,`${platform}-server-${run}.log`),{flags:'wx'}),server=spawn(java,['-XX:ActiveProcessorCount=4','-Xms256M','-Xmx768M','-jar','server.jar','--nogui'],{cwd:root,windowsHide:true,stdio:['pipe','pipe','pipe']});
  let output='',ended=false,exit,ready=false;const capture=b=>{log.write(b);output+=b;if(output.includes('Done ('))ready=true;};server.stdout.on('data',capture);server.stderr.on('data',capture);server.once('close',code=>{exit=code;ended=true;log.end();});server.once('error',e=>{output+=e.stack;ended=true;exit=-1;});
  emit('BOOT',{platform,port,pid:server.pid,sha256:sha});
  try{
    await wait(()=>{if(ended)throw Error(output.slice(-2500));return ready;},platform+' ready');assert(output.includes('EssentialsDX v0.3.0-SNAPSHOT'));
    const evidence=fs.createWriteStream(path.join(folder,`${platform}-client-${run}.jsonl`),{flags:'wx'}),client=spawn(process.execPath,[path.join(__dirname,'visual-revamp.cjs'),platform,String(port),folder],{env:process.env,windowsHide:true,stdio:['ignore','pipe','pipe']});
    let text='';client.stdout.on('data',b=>{evidence.write(b);text+=b;});client.stderr.on('data',b=>{evidence.write(b);text+=b;});
    const code=await new Promise((resolve,reject)=>{client.once('error',reject);client.once('close',resolve);});evidence.end();assert.equal(code,0,text.slice(-3000));assert(text.includes('"event":"PASS"'));
    emit('CLIENT_PASS',{platform,sha256:sha});
  }finally{if(!ended){server.stdin.write('stop\n');await wait(()=>ended,platform+' shutdown',60000);}server.stdin.end();await stopped(port);emit('STOPPED',{platform,exitCode:exit});}
  assert.equal(exit,0);assert(!/Error occurred while (?:enabling|disabling) EssentialsDX/.test(output));
  fs.writeFileSync(path.join(folder,`${platform}-result-${run}.json`),JSON.stringify({platform,port,root,cachedTerrainFrom:terrainSource,clientEvidence:`${platform}-client-${run}.jsonl`,sha256:sha,version:'0.3.0-SNAPSHOT',exitCode:exit,scope:'Native menu content and click regression, not rendered-client or audio acceptance'},null,2),{flag:'wx'});
}emit('PASS',{platforms,sha256:sha});})().catch(error=>{emit('FAIL',{message:error.message,stack:error.stack});process.exitCode=1;});
