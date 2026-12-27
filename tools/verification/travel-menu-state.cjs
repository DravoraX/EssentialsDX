// Independent read-only assertions after named disposable fixtures stop. Never production.
const fs=require('node:fs'),path=require('node:path'),net=require('node:net'),assert=require('node:assert/strict'),crypto=require('node:crypto');
const ports={folia:25580,paper:25579,spigot:25583,purpur:25584},platform=process.argv[2];assert(ports[platform]);
const base='C:/Users/ZenBook/.codex/tmp/edx-native-20260915',root=path.join(base,platform);
const evidence=path.resolve(__dirname,'../../private/acceptance-20261016-travel-menus'),backup=path.join(evidence,'backups',platform);
const candidate=JSON.parse(fs.readFileSync(path.join(evidence,'candidate.json'),'utf8'));
const deps=process.env.EDX_CLIENT_DEPENDENCIES;assert(deps);const nbt=require(path.join(deps,'prismarine-nbt'));
const actor='76045f59-19b2-36f7-a1b6-35624eb84525';
const hash=f=>crypto.createHash('sha256').update(fs.readFileSync(f)).digest('hex');
async function player(file){return nbt.simplify((await nbt.parse(fs.readFileSync(file))).parsed);}
function section(file,key){const lines=fs.readFileSync(file,'utf8').replaceAll('\r','').split('\n'),start=lines.findIndex(l=>l.startsWith(key+':'));
  // The repository omits empty groups. Absence must match absence, not require a fabricated YAML section.
  if(start<0)return null;let end=start+1;while(end<lines.length&&(!lines[end]||/^\s/.test(lines[end])))end++;
  return lines.slice(start,end).join('\n').trimEnd();}
(async()=>{
  await new Promise((resolve,reject)=>{const s=net.connect({host:'127.0.0.1',port:ports[platform]});s.setTimeout(3000);
    s.once('connect',()=>{s.destroy();reject(Error('Stop fixture first'));});s.once('timeout',()=>{s.destroy();reject(Error('Cannot verify stopped fixture'));});
    s.once('error',e=>e.code==='ECONNREFUSED'?resolve():reject(e));});
  const plugins=path.join(root,'plugins');assert.deepEqual(fs.readdirSync(plugins).filter(n=>/^EssentialsDX.*\.jar$/.test(n)),['EssentialsDX-0.2.16.jar']);
  assert.equal(hash(path.join(plugins,'EssentialsDX-0.2.16.jar')),candidate.sha256);
  assert.equal(hash(path.join(backup,'EssentialsDX-0.2.15.jar')),'fa1efe6efdba3215badae3c2eb23885e2d69bcb5072c2aacc4eadb215c645683');
  for(const dir of [plugins,path.join(plugins,'.paper-remapped')])if(fs.existsSync(dir))assert(!fs.readdirSync(dir).some(n=>/NativeTravelMenuFixture.*\.jar$/i.test(n)));
  assert(!JSON.parse(fs.readFileSync(path.join(root,'ops.json'),'utf8')).some(o=>o.uuid===actor||o.name==='DXNoPerm'));
  const before=await player(path.join(backup,'native-players',actor+'.dat')),after=await player(path.join(root,'world/playerdata',actor+'.dat'));
  assert.deepEqual(after.Inventory,before.Inventory,'Menu items reached native player storage');assert.equal(after.Dimension,before.Dimension);
  assert.equal(after.Pos.length,3);for(let axis=0;axis<3;axis++)assert(Math.abs(after.Pos[axis]-before.Pos[axis])<0.15,'Unexpected actor movement');
  const locations=path.join(plugins,'EssentialsDX/data/locations.yml'),old=path.join(backup,'plugin-data/data/locations.yml');
  assert(!fs.readFileSync(locations,'utf8').includes('edx_gui_probe'));
  for(const key of ['homes','warps'])assert.equal(section(locations,key),section(old,key),'Original '+key+' definitions changed');
  const events=fs.readdirSync(evidence).filter(f=>/^native-supervisor-\d+\.log$/.test(f))
    .flatMap(f=>fs.readFileSync(path.join(evidence,f),'utf8').trim().split(/\r?\n/).filter(Boolean).map(JSON.parse));
  const boots=events.filter(e=>e.event==='BOOT'&&e.value.platform===platform).sort((a,b)=>b.at-a.at);assert(boots.length);
  const latest=boots[0];assert.equal(latest.value.artifactSha256,candidate.sha256);
  const passed=events.find(e=>e.event==='PLATFORM_PASS'&&e.value.platform===platform&&e.value.run===latest.value.run);assert(passed,'Latest native run must pass');
  const menu=fs.readFileSync(path.join(evidence,'native',passed.value.menus),'utf8').trim().split(/\r?\n/).map(JSON.parse);
  assert(!menu.some(e=>['FAIL','CLEANUP_FAILURE','CLIENT_ERROR'].includes(e.event)));
  assert(menu.some(e=>e.event==='PASS'&&e.value.artifactSha256===candidate.sha256));assert.equal(menu.filter(e=>e.event==='CHECK').length,5);
  assert(menu.some(e=>e.event==='CHAT'&&e.value.name==='DXAudit'&&e.value.text==='travel_fixture_restore'));
  console.log(JSON.stringify({event:'PASS',platform,artifactSha256:candidate.sha256,nativeMenuGroups:5,actorNonOp:true,
    actorInventoryPreserved:true,actorDimensionAndPositionPreserved:true,originalHomesAndWarpsPreserved:true,
    probeWarpRemoved:true,helperRemoved:true,grantRestorationAcknowledged:true,nativeEvidence:passed.value.menus}));
})().catch(error=>{console.error(error);process.exitCode=1;});
