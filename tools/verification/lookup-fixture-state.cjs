// Independent, read-only post-stop assertions for the exact disposable lookup candidate.
const fs=require('node:fs'),path=require('node:path'),net=require('node:net'),assert=require('node:assert/strict'),crypto=require('node:crypto');
const platform=process.argv[2],ports={paper:25579,folia:25580,spigot:25583,purpur:25584};assert(ports[platform]);
const root=path.join('C:/Users/ZenBook/.codex/tmp/edx-native-20260915',platform),project=path.resolve(__dirname,'../..');
const evidence=path.join(project,'private/acceptance-20261016-command-coverage'),candidate=JSON.parse(fs.readFileSync(path.join(evidence,'candidate.json'),'utf8'));
const deps=process.env.EDX_CLIENT_DEPENDENCIES;assert(deps);const nbt=require(path.join(deps,'prismarine-nbt'));
const ids={DXAudit:'80a81c62-b964-31eb-815b-a016c58cb9b2',DXRegion2:'350f43d8-fbab-30ea-bc53-56ce4e1a1338',DXNoPerm:'76045f59-19b2-36f7-a1b6-35624eb84525'};
async function native(file){return nbt.simplify((await nbt.parse(fs.readFileSync(file))).parsed);}
(async()=>{
  await new Promise((resolve,reject)=>{const s=net.connect({host:'127.0.0.1',port:ports[platform]});s.setTimeout(3000);
    s.once('connect',()=>{s.destroy();reject(Error('Stop fixture first'));});s.once('timeout',()=>{s.destroy();reject(Error('Cannot verify stopped fixture'));});
    s.once('error',e=>e.code==='ECONNREFUSED'?resolve():reject(e));});
  const plugins=path.join(root,'plugins');assert.deepEqual(fs.readdirSync(plugins).filter(f=>/^EssentialsDX.*\.jar$/.test(f)),['EssentialsDX-0.2.15.jar']);
  assert.equal(crypto.createHash('sha256').update(fs.readFileSync(path.join(plugins,'EssentialsDX-0.2.15.jar'))).digest('hex'),candidate.sha256);
  for(const folder of [plugins,path.join(plugins,'.paper-remapped')])if(fs.existsSync(folder))assert(!fs.readdirSync(folder).some(f=>/NativeLookupFixture.*\.jar$/i.test(f)));
  const ops=JSON.parse(fs.readFileSync(path.join(root,'ops.json'),'utf8'));assert(!ops.some(x=>x.uuid===ids.DXNoPerm||x.name==='DXNoPerm'));
  const lines=fs.readFileSync(path.join(plugins,'EssentialsDX/data/profiles.yml'),'utf8').split(/\r?\n/);
  const start=lines.indexOf('  '+ids.DXRegion2+':');assert(start>=0,'Expected canonical profile section');const section=[];
  for(let i=start+1;i<lines.length&&(lines[i].startsWith('    ')||!lines[i].trim());i++)section.push(lines[i]);
  assert(!section.some(line=>/^    nickname:/.test(line)),'Restored null nickname must be absent from canonical profile serialization');
  const player=await native(path.join(root,'world/playerdata',ids.DXRegion2+'.dat'));
  const maximum=player.attributes?.find(a=>a.id==='minecraft:max_health');assert.equal(maximum?.base??20,20);assert(!maximum?.modifiers?.length);
  assert.deepEqual(player.Inventory,[]);
  const beforeActor=path.join(evidence,'backups',platform,'native-players',ids.DXNoPerm+'.dat');
  if(fs.existsSync(beforeActor)){const before=await native(beforeActor),after=await native(path.join(root,'world/playerdata',ids.DXNoPerm+'.dat'));
    assert.deepEqual(after.Inventory,before.Inventory,'Denial/lookup player inventory changed');}
  const nativeFiles=fs.readdirSync(path.join(evidence,'native'));
  const logs=nativeFiles.filter(f=>f.startsWith(platform+'-')&&/-(lookup|denials)-\d+\.jsonl$/.test(f));
  const events=logs.flatMap(f=>fs.readFileSync(path.join(evidence,'native',f),'utf8').trim().split(/\r?\n/).map(JSON.parse));
  assert(!events.some(e=>['FAIL','CLEANUP_FAILURE','CLIENT_ERROR'].includes(e.event)));
  const passed=events.filter(e=>e.event==='PASS');assert(passed.some(e=>e.value.mode==='lookup'));
  const denied=events.filter(e=>e.event==='DENIED');assert.equal(denied.length,134);assert.equal(new Set(denied.map(e=>e.value.command)).size,134);
  assert(passed.some(e=>e.value.mode==='denials'&&e.value.requests===134&&e.value.artifactSha256===candidate.sha256));
  console.log(JSON.stringify({event:'PASS',platform,artifactSha256:candidate.sha256,nativeDeniedLabels:134,lookupAndMaximumHealth:'PASS',
    restoredNickname:null,restoredMaximumHealthBase:20,nonOpActor:true,actorInventoryPreserved:true,temporaryHelperRemoved:true}));
})().catch(error=>{console.error(error);process.exitCode=1;});
