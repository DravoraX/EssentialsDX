// Sequential fixed disposable fixtures. Backups and failed attempts are retained; never live.
const fs=require('node:fs'),path=require('node:path'),net=require('node:net'),assert=require('node:assert/strict'),crypto=require('node:crypto');
const {spawn}=require('node:child_process');
const fixtures={folia:25580,paper:25579,spigot:25583,purpur:25584},args=process.argv.slice(2);
const first=args.find(a=>!a.startsWith('--'))||'folia';assert(fixtures[first]);assert(args.every(a=>a===first||['--resume','--only'].includes(a)));
const base='C:/Users/ZenBook/.codex/tmp/edx-native-20260915',parent=path.resolve(__dirname,'../../private/acceptance-20261016-travel-menus');
const folder=path.join(parent,'native');fs.mkdirSync(folder,{recursive:true});
const candidate=JSON.parse(fs.readFileSync(path.join(parent,'candidate.json'),'utf8')),helper=path.join(parent,'helper/NativeTravelMenuFixture.jar');
const oldHash='fa1efe6efdba3215badae3c2eb23885e2d69bcb5072c2aacc4eadb215c645683';
const java='C:/Users/ZenBook/.codex/tmp/edx-jdk21-20260911/runtime/jdk21.0.12_9/bin/java.exe';
const hash=f=>crypto.createHash('sha256').update(fs.readFileSync(f)).digest('hex');
assert.equal(candidate.version,'0.2.16');assert.equal(hash(candidate.candidatePath),candidate.sha256);assert(fs.existsSync(helper));assert(process.env.EDX_CLIENT_DEPENDENCIES);
const emit=(event,value)=>console.log(JSON.stringify({at:Date.now(),event,value})),delay=ms=>new Promise(r=>setTimeout(r,ms));
async function wait(test,label,ms){const start=Date.now();while(!test()){if(Date.now()-start>ms)throw Error('Timeout: '+label);await delay(100);}}
async function stopped(port){await new Promise((resolve,reject)=>{const s=net.connect({host:'127.0.0.1',port});s.setTimeout(3000);
  s.once('connect',()=>{s.destroy();reject(Error('Existing fixture listener: '+port));});s.once('timeout',()=>{s.destroy();reject(Error('Cannot verify stopped fixture'));});
  s.once('error',e=>e.code==='ECONNREFUSED'?resolve():reject(e));});}
async function client(script,args,platform){const file=`${platform}-${script.replace('.cjs','')}-${Date.now()}.jsonl`;
  const stream=fs.createWriteStream(path.join(folder,file),{flags:'wx'}),child=spawn(process.execPath,[path.join(__dirname,script),...args],{windowsHide:true,env:process.env,stdio:['ignore','pipe','pipe']});
  let output='';child.stdout.on('data',b=>{stream.write(b);output+=b;});child.stderr.on('data',b=>{stream.write(b);output+=b;});
  const code=await new Promise((resolve,reject)=>{child.once('error',reject);child.once('close',resolve);});stream.end();
  assert.equal(code,0,`${platform}/${script}: ${output.slice(-2400)}`);if(script!=='fixture-admin.cjs')assert(output.includes('"event":"PASS"'));
  emit('CLIENT_PASS',{platform,script,evidence:file});return file;
}
(async()=>{
  const names=Object.keys(fixtures),selected=args.includes('--only')?[first]:names.slice(names.indexOf(first));
  for(const platform of selected){const port=fixtures[platform];await stopped(port);
    const root=path.join(base,platform),plugins=path.join(root,'plugins'),backup=path.join(parent,'backups',platform),run=Date.now();
    const properties=fs.readFileSync(path.join(root,'server.properties'),'utf8');assert.match(properties,/^server-ip=127\.0\.0\.1\s*$/m);
    assert.match(properties,new RegExp(`^server-port=${port}\\s*$`,'m'));assert.match(fs.readFileSync(path.join(root,'eula.txt'),'utf8'),/^eula=true\s*$/m);
    assert(!fs.existsSync(path.join(plugins,'NativeTravelMenuFixture.jar')),'Unexpected helper');
    assert(!fs.readFileSync(path.join(plugins,'EssentialsDX/data/locations.yml'),'utf8').includes('edx_gui_probe'),'Unclean probe; review before resuming');
    if(fs.existsSync(backup)){
      assert(args.includes('--resume'),'Existing backup: explicit --resume required after reviewing failure');
      assert.deepEqual(fs.readdirSync(plugins).filter(n=>/^EssentialsDX.*\.jar$/.test(n)),['EssentialsDX-0.2.16.jar']);
      assert.equal(hash(path.join(plugins,'EssentialsDX-0.2.16.jar')),candidate.sha256);assert.equal(hash(path.join(backup,'EssentialsDX-0.2.15.jar')),oldHash);
      emit('RESUME_WITHOUT_DATA_ROLLBACK',{platform,backup});
    }else{
      assert.deepEqual(fs.readdirSync(plugins).filter(n=>/^EssentialsDX.*\.jar$/.test(n)),['EssentialsDX-0.2.15.jar']);
      const old=path.join(plugins,'EssentialsDX-0.2.15.jar');assert.equal(hash(old),oldHash);
      fs.mkdirSync(backup,{recursive:true});fs.cpSync(path.join(plugins,'EssentialsDX'),path.join(backup,'plugin-data'),{recursive:true,errorOnExist:true,force:false});
      fs.mkdirSync(path.join(backup,'native-players'));
      for(const id of ['80a81c62-b964-31eb-815b-a016c58cb9b2','350f43d8-fbab-30ea-bc53-56ce4e1a1338','76045f59-19b2-36f7-a1b6-35624eb84525'])
        for(const suffix of ['.dat','.dat_old']){const f=path.join(root,'world/playerdata',id+suffix);if(fs.existsSync(f))fs.copyFileSync(f,path.join(backup,'native-players',id+suffix),fs.constants.COPYFILE_EXCL);}
      fs.renameSync(old,path.join(backup,'EssentialsDX-0.2.15.jar'));fs.copyFileSync(candidate.candidatePath,path.join(plugins,'EssentialsDX-0.2.16.jar'),fs.constants.COPYFILE_EXCL);
    }
    fs.copyFileSync(helper,path.join(plugins,'NativeTravelMenuFixture.jar'),fs.constants.COPYFILE_EXCL);
    const serverLog=fs.createWriteStream(path.join(folder,`${platform}-server-${run}.log`),{flags:'wx'});
    const server=spawn(java,['-Xms256M','-Xmx1024M','-jar','server.jar','--nogui'],{cwd:root,windowsHide:true,stdio:['pipe','pipe','pipe']});
    let ended=false,exit=null,ready=false,failure,tail='',all='';const capture=b=>{serverLog.write(b);all+=b;tail=(tail+String(b)).slice(-3000);if(tail.includes('Done ('))ready=true;};
    server.stdout.on('data',capture);server.stderr.on('data',capture);server.once('error',e=>{failure=e;ended=true;});server.once('close',code=>{ended=true;exit=code;serverLog.end();});
    emit('BOOT',{platform,pid:server.pid,run,artifactSha256:candidate.sha256});
    try{
      await wait(()=>{if(ended)throw failure||Error('Server exited before ready');return ready;},platform+' startup',180000);
      assert(all.includes('Enabling NativeTravelMenuFixture')&&!all.includes('Error occurred while enabling NativeTravelMenuFixture'));
      const menus=await client('travel-menus.cjs',[platform],platform);
      await client('economy-ledger.cjs',[String(port)],platform);await client('runtime-smoke.cjs',[String(port)],platform);
      await client('fixture-admin.cjs',[platform,'stop'],platform);await wait(()=>ended,platform+' clean exit',60000);assert.equal(exit,0);
      emit('PLATFORM_PASS',{platform,run,menus,exitCode:exit});
    }finally{
      if(!ended){server.stdin.write('stop\n');await wait(()=>ended,platform+' failure cleanup exit',60000);}
      await stopped(port);server.stdin.end();fs.copyFileSync(path.join(root,'logs/latest.log'),path.join(folder,`${platform}-final-server-${run}.log`),fs.constants.COPYFILE_EXCL);
      const removed=path.join(backup,'removed-addons-'+run);fs.mkdirSync(removed);
      for(const file of [path.join(plugins,'NativeTravelMenuFixture.jar'),path.join(plugins,'.paper-remapped/NativeTravelMenuFixture.jar')])
        if(fs.existsSync(file))fs.renameSync(file,path.join(removed,file.includes('.paper-remapped')?'remapped-helper.jar':'helper.jar'));
      emit('HELPER_REMOVED',{platform,backup});
    }
  }
  emit('PASS',{platforms:selected,artifactSha256:candidate.sha256});
})().catch(error=>{emit('FAIL',{message:error.message,stack:error.stack});process.exitCode=1;});
