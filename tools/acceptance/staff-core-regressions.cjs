// Starts/stops ONLY the three fixed disposable loopback fixtures, one at a time.
// Existing EULA acceptance is required. Never use as a production launcher.
const fs=require('node:fs'),path=require('node:path'),net=require('node:net'),assert=require('node:assert/strict'),crypto=require('node:crypto');
const {spawn}=require('node:child_process');
const fixtures={paper:25579,spigot:25583,purpur:25584},base='C:/Users/ZenBook/.codex/tmp/edx-native-20260915';
const java='C:/Users/ZenBook/.codex/tmp/edx-jdk21-20260911/runtime/jdk21.0.12_9/bin/java.exe';
const expected='fc8eda6591127c45a43d131b3917ba64a970360c0fc87b406fa23ff3e86cf2cc';
const folder=path.resolve(__dirname,'../../private/acceptance-20261015-staff-actions/native');fs.mkdirSync(folder,{recursive:true});
assert(process.env.EDX_CLIENT_DEPENDENCIES,'Set EDX_CLIENT_DEPENDENCIES');
const emit=(event,value)=>console.log(JSON.stringify({at:Date.now(),event,value}));
const delay=ms=>new Promise(resolve=>setTimeout(resolve,ms));
async function stopped(port){await new Promise((resolve,reject)=>{const s=net.connect({host:'127.0.0.1',port});s.setTimeout(3000);
  s.once('connect',()=>{s.destroy();reject(Error('Fixture already listening: '+port));});s.once('timeout',()=>{s.destroy();reject(Error('Cannot verify stopped port'));});
  s.once('error',e=>e.code==='ECONNREFUSED'?resolve():reject(e));});}
async function wait(test,label,timeout){const at=Date.now();while(!test()){if(Date.now()-at>timeout)throw Error('Timeout: '+label);await delay(100);}}
async function client(script,args,platform){const name=`${platform}-${script.replace('.cjs','')}-${Date.now()}.jsonl`;
  const stream=fs.createWriteStream(path.join(folder,name),{flags:'wx'}),child=spawn(process.execPath,[path.join(__dirname,script),...args],{windowsHide:true,env:process.env,stdio:['ignore','pipe','pipe']});
  child.stdout.pipe(stream,{end:false});child.stderr.pipe(stream,{end:false});
  let output='';child.stdout.on('data',b=>output+=b);child.stderr.on('data',b=>output+=b);
  const code=await new Promise((resolve,reject)=>{child.once('error',reject);child.once('close',resolve);});stream.end();
  assert.equal(code,0,`${platform}/${script} failed; inspect ${name}: ${output.slice(-1500)}`);
  if(script!=='fixture-admin.cjs')assert(output.includes('"event":"PASS"'),script+' had no PASS');
  emit('CLIENT_PASS',{platform,script,evidence:name});}
(async()=>{
  for(const [platform,port]of Object.entries(fixtures)){
    await stopped(port);const root=path.join(base,platform),properties=fs.readFileSync(path.join(root,'server.properties'),'utf8');
    assert.match(properties,/^server-ip=127\.0\.0\.1\s*$/m);assert.match(properties,new RegExp(`^server-port=${port}\\s*$`,'m'));
    assert.match(fs.readFileSync(path.join(root,'eula.txt'),'utf8'),/^eula=true\s*$/m);
    assert.equal(crypto.createHash('sha256').update(fs.readFileSync(path.join(root,'plugins/EssentialsDX-0.2.14.jar'))).digest('hex'),expected);
    const serverLog=fs.createWriteStream(path.join(folder,`${platform}-regression-server-${Date.now()}.log`),{flags:'wx'});
    const server=spawn(java,['-Xms256M','-Xmx1024M','-jar','server.jar','--nogui'],{cwd:root,windowsHide:true,stdio:['pipe','pipe','pipe']});
    let ready=false,ended=false,exitCode=null,error,tail='';
    server.stdout.on('data',b=>{serverLog.write(b);tail=(tail+String(b)).slice(-2000);if(tail.includes('Done ('))ready=true;});server.stderr.on('data',b=>serverLog.write(b));
    server.on('close',code=>{ended=true;exitCode=code;});server.on('error',e=>{error=e;ended=true;});
    emit('BOOT',{platform,pid:server.pid});
    try{
      await wait(()=>{if(ended)throw error||Error(platform+' stopped before ready');return ready;},platform+' startup',180000);
      await client('staff-actions.cjs',[platform],platform);
      await client('economy-ledger.cjs',[String(port)],platform);
      await client('runtime-smoke.cjs',[String(port)],platform);
      await client('fixture-admin.cjs',[platform,'stop'],platform);
      await wait(()=>ended,platform+' clean exit',45000);assert.equal(exitCode,0);emit('PLATFORM_PASS',{platform,exitCode});
    }finally{
      if(!ended){emit('CLEANUP_STOP',platform);server.stdin.write('stop\n');await wait(()=>ended,platform+' cleanup exit',45000);}
      serverLog.end();server.stdin.end();
      fs.copyFileSync(path.join(root,'logs/latest.log'),path.join(folder,`${platform}-final-core-server.log`));
    }
  }
  emit('PASS',{platforms:Object.keys(fixtures),artifactSha256:expected});
})().catch(error=>{emit('FAIL',{message:error.message,stack:error.stack});process.exitCode=1;});
