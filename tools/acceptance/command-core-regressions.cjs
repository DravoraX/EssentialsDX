// Exclusive, sequential supervisor for four fixed disposable loopback fixtures. Never production.
const fs=require('node:fs'),path=require('node:path'),net=require('node:net'),assert=require('node:assert/strict'),crypto=require('node:crypto');
const {spawn}=require('node:child_process');
const base='C:/Users/ZenBook/.codex/tmp/edx-native-20260915',fixtures={folia:25580,paper:25579,spigot:25583,purpur:25584};
const java='C:/Users/ZenBook/.codex/tmp/edx-jdk21-20260911/runtime/jdk21.0.12_9/bin/java.exe';
const folder=path.resolve(__dirname,'../../private/acceptance-20261016-command-coverage/native');fs.mkdirSync(folder,{recursive:true});
const parent=path.dirname(folder),candidate=JSON.parse(fs.readFileSync(path.join(parent,'candidate.json'),'utf8'));
const helper=path.join(parent,'helper/NativeLookupFixture.jar'),oldHash='fc8eda6591127c45a43d131b3917ba64a970360c0fc87b406fa23ff3e86cf2cc';
assert.equal(candidate.version,'0.2.15');assert(process.env.EDX_CLIENT_DEPENDENCIES);
const hash=f=>crypto.createHash('sha256').update(fs.readFileSync(f)).digest('hex');assert.equal(hash(candidate.candidatePath),candidate.sha256);assert(fs.existsSync(helper));
const emit=(event,value)=>console.log(JSON.stringify({at:Date.now(),event,value})),delay=ms=>new Promise(r=>setTimeout(r,ms));
async function wait(test,label,ms){const start=Date.now();while(!test()){if(Date.now()-start>ms)throw Error('Timeout: '+label);await delay(100);}}
async function stopped(port){await new Promise((resolve,reject)=>{const s=net.connect({host:'127.0.0.1',port});s.setTimeout(3000);
  s.once('connect',()=>{s.destroy();reject(Error('Existing fixture listener: '+port));});s.once('timeout',()=>{s.destroy();reject(Error('Cannot verify stopped fixture'));});
  s.once('error',e=>e.code==='ECONNREFUSED'?resolve():reject(e));});}
async function client(script,args,platform){const file=`${platform}-${script.replace('.cjs','')}-${Date.now()}.jsonl`;
  const stream=fs.createWriteStream(path.join(folder,file),{flags:'wx'}),child=spawn(process.execPath,[path.join(__dirname,script),...args],{windowsHide:true,env:process.env,stdio:['ignore','pipe','pipe']});
  let output='',pending='';child.stdout.on('data',b=>{stream.write(b);output+=b;pending+=b;const lines=pending.split('\n');pending=lines.pop();for(const line of lines){try{const e=JSON.parse(line);if(e.event==='PROGRESS')emit('CLIENT_PROGRESS',{platform,...e.value});}catch{}}});
  child.stderr.on('data',b=>{stream.write(b);output+=b;});
  const code=await new Promise((resolve,reject)=>{child.once('error',reject);child.once('close',resolve);});stream.end();
  assert.equal(code,0,`${platform}/${script}: ${output.slice(-1800)}`);if(script!=='fixture-admin.cjs')assert(output.includes('"event":"PASS"'));
  emit('CLIENT_PASS',{platform,script,args,evidence:file});
}
(async()=>{
  for(const [platform,port]of Object.entries(fixtures)){
    await stopped(port);const root=path.join(base,platform),plugins=path.join(root,'plugins'),backup=path.join(parent,'backups',platform);
    const properties=fs.readFileSync(path.join(root,'server.properties'),'utf8');assert.match(properties,/^server-ip=127\.0\.0\.1\s*$/m);
    assert.match(properties,new RegExp(`^server-port=${port}\\s*$`,'m'));assert.match(fs.readFileSync(path.join(root,'eula.txt'),'utf8'),/^eula=true\s*$/m);
    assert.deepEqual(fs.readdirSync(plugins).filter(n=>/^EssentialsDX.*\.jar$/.test(n)),['EssentialsDX-0.2.14.jar']);
    const old=path.join(plugins,'EssentialsDX-0.2.14.jar');assert.equal(hash(old),oldHash);assert(!fs.existsSync(backup),'Never overwrite previous acceptance evidence');
    assert(!fs.existsSync(path.join(plugins,'NativeLookupFixture.jar')),'Unexpected preexisting helper');
    fs.mkdirSync(backup,{recursive:true});fs.cpSync(path.join(plugins,'EssentialsDX'),path.join(backup,'plugin-data'),{recursive:true,force:false,errorOnExist:true});
    fs.mkdirSync(path.join(backup,'native-players'));
    for(const id of ['80a81c62-b964-31eb-815b-a016c58cb9b2','350f43d8-fbab-30ea-bc53-56ce4e1a1338','76045f59-19b2-36f7-a1b6-35624eb84525'])
      for(const suffix of ['.dat','.dat_old']){const f=path.join(root,'world/playerdata',id+suffix);if(fs.existsSync(f))fs.copyFileSync(f,path.join(backup,'native-players',id+suffix),fs.constants.COPYFILE_EXCL);}
    fs.renameSync(old,path.join(backup,'EssentialsDX-0.2.14.jar'));
    fs.copyFileSync(candidate.candidatePath,path.join(plugins,'EssentialsDX-0.2.15.jar'),fs.constants.COPYFILE_EXCL);
    fs.copyFileSync(helper,path.join(plugins,'NativeLookupFixture.jar'),fs.constants.COPYFILE_EXCL);
    const serverLog=fs.createWriteStream(path.join(folder,`${platform}-server-${Date.now()}.log`),{flags:'wx'});
    const server=spawn(java,['-Xms256M','-Xmx1024M','-jar','server.jar','--nogui'],{cwd:root,windowsHide:true,stdio:['pipe','pipe','pipe']});
    let ended=false,exit=null,ready=false,failure,tail='',all='';
    const capture=b=>{serverLog.write(b);all+=b;tail=(tail+String(b)).slice(-3000);if(tail.includes('Done ('))ready=true;};server.stdout.on('data',capture);server.stderr.on('data',capture);
    server.once('error',e=>{failure=e;ended=true;});server.once('close',code=>{ended=true;exit=code;serverLog.end();});
    emit('BOOT',{platform,pid:server.pid,artifactSha256:candidate.sha256});
    try{
      await wait(()=>{if(ended)throw failure||Error('Server exited before ready');return ready;},platform+' startup',180000);
      assert(all.includes('Enabling NativeLookupFixture')&&!all.includes('Error occurred while enabling NativeLookupFixture'),'Private helper failed to enable');
      await client('lookup-and-denials.cjs',['lookup',platform],platform);
      await client('lookup-and-denials.cjs',['denials',platform],platform);
      await client('economy-ledger.cjs',[String(port)],platform);
      await client('runtime-smoke.cjs',[String(port)],platform);
      await client('fixture-admin.cjs',[platform,'stop'],platform);
      await wait(()=>ended,platform+' clean exit',60000);assert.equal(exit,0);emit('PLATFORM_PASS',{platform,exitCode:exit});
    }finally{
      if(!ended){server.stdin.write('stop\n');await wait(()=>ended,platform+' failure cleanup exit',60000);}
      await stopped(port);server.stdin.end();
      fs.copyFileSync(path.join(root,'logs/latest.log'),path.join(folder,`${platform}-final-server.log`),fs.constants.COPYFILE_EXCL);
      const removed=path.join(backup,'removed-addons');fs.mkdirSync(removed);
      for(const file of [path.join(plugins,'NativeLookupFixture.jar'),path.join(plugins,'.paper-remapped/NativeLookupFixture.jar')])
        if(fs.existsSync(file))fs.renameSync(file,path.join(removed,file.includes('.paper-remapped')?'remapped-helper.jar':'helper.jar'));
      emit('HELPER_REMOVED',{platform,backup});
    }
  }
  emit('PASS',{platforms:Object.keys(fixtures),artifactSha256:candidate.sha256,canonicalDenialsPerPlatform:117,aliasDenialsPerPlatform:17});
})().catch(error=>{emit('FAIL',{message:error.message,stack:error.stack});process.exitCode=1;});
