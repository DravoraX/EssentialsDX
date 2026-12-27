// Exact-artifact, read-only acceptance aggregation. No live server/data access.
const fs=require('node:fs'),path=require('node:path'),crypto=require('node:crypto'),net=require('node:net'),assert=require('node:assert/strict');
const {DatabaseSync}=require('node:sqlite');
const repo=path.resolve(__dirname,'../..'),folder=path.join(repo,'private/acceptance-20261016-visual-revamp'),mirror='C:/Users/ZenBook/.codex/tmp/edx-next-build-20260911';
const jar=process.argv[2];assert(jar&&fs.existsSync(jar));const hash=file=>crypto.createHash('sha256').update(fs.readFileSync(file)).digest('hex'),sha=hash(jar);
const deps=process.env.EDX_CLIENT_DEPENDENCIES;assert(deps);const nbt=require(path.join(deps,'prismarine-nbt'));
const walk=dir=>fs.readdirSync(dir,{withFileTypes:true}).flatMap(e=>e.isDirectory()?walk(path.join(dir,e.name)):[path.join(dir,e.name)]);
const plain=x=>typeof x==='string'?x:Array.isArray(x)?x.map(plain).join(''):x&&typeof x==='object'?(x.text||x['']||x.translate||'')+plain(x.extra||[]):'';
const style=/<\/?(?:title|aqua|sky|heading|body|muted|lime|action|warning|orange|red|green|gradient)(?::[^>]*)?>/;
function titleColours(component,inherited){if(typeof component==='string'){assert(!/[\p{L}\p{N}]/u.test(component)||inherited==='#164e63');return;}if(Array.isArray(component)){component.forEach(c=>titleColours(c,inherited));return;}if(!component)return;
 // A purely decorative middot may be muted; all meaningful title text must be dark.
 const colour=(component.color||inherited||'').toLowerCase();if(/[\p{L}\p{N}]/u.test(component.text||''))assert.equal(colour,'#164e63','Unreadable native title colour: '+plain(component));(component.extra||[]).forEach(c=>titleColours(c,colour));}
async function stopped(port){await new Promise((resolve,reject)=>{const s=net.connect({host:'127.0.0.1',port});s.once('connect',()=>{s.destroy();reject(Error('Stop owned fixture port '+port));});s.once('error',e=>e.code==='ECONNREFUSED'?resolve():reject(e));});}
(async()=>{
 const xmls=walk(path.join(mirror,'build/test-results/test')).filter(p=>p.endsWith('.xml'));let tests=0,failures=0,errors=0,skipped=0;
 for(const file of xmls){const root=fs.readFileSync(file,'utf8').match(/<testsuite\s+[^>]+>/)?.[0];assert(root,file);for(const key of ['tests','failures','errors','skipped']){const value=Number(root.match(new RegExp(`\\b${key}="(\\d+)"`))?.[1]||0);if(key==='tests')tests+=value;else if(key==='failures')failures+=value;else if(key==='errors')errors+=value;else skipped+=value;}}
 assert(tests>=1288);assert.equal(failures+errors+skipped,0);const build=fs.readFileSync(path.join(folder,'full-build-final.log'),'utf8');assert(build.includes('BUILD SUCCESSFUL'));assert.equal(hash(path.join(mirror,'build/private-release/EssentialsDX-0.3.0-SNAPSHOT-obfuscated.jar')),sha);
 let inputs=0;for(const directory of ['src','config','gradle']){const files=walk(path.join(repo,directory));assert.deepEqual(files.map(p=>path.relative(repo,p)).sort(),walk(path.join(mirror,directory)).map(p=>path.relative(mirror,p)).sort());for(const file of files){assert.equal(hash(file),hash(path.join(mirror,path.relative(repo,file))),file);inputs++;}}
 for(const file of ['build.gradle.kts','settings.gradle.kts','gradle.properties','gradlew','gradlew.bat','LICENSE','NOTICE','THIRD_PARTY_NOTICES.md']){assert.equal(hash(path.join(repo,file)),hash(path.join(mirror,file)));inputs++;}
 const native=[];for(const platform of ['paper','folia','purpur','spigot']){
  const result=fs.readdirSync(folder).filter(n=>n.startsWith(platform+'-result-')&&n.endsWith('.json')).sort().map(n=>JSON.parse(fs.readFileSync(path.join(folder,n),'utf8'))).filter(r=>r.sha256===sha&&r.exitCode===0).at(-1);assert(result,'Missing final native acceptance '+platform);assert(result.root.replaceAll('\\','/').startsWith('C:/Users/ZenBook/.codex/tmp/edx-visual-20261016/'));await stopped(result.port);
  assert(!fs.existsSync(path.join(result.root,'plugins/NativeVisualAudit.jar')),'Final run must be observer-free');
  const events=fs.readFileSync(path.join(folder,result.clientEvidence),'utf8').trim().split(/\r?\n/).map(line=>JSON.parse(line));const pass=events.find(e=>e.event==='PASS');assert(pass&&pass.value.nonOpDenied);const menus=JSON.parse(fs.readFileSync(path.join(folder,pass.value.menusFile),'utf8'));assert(menus.length>=51);
  let labels=0;for(const menu of menus){titleColours(menu.title);for(const entry of menu.items)for(const component of entry.item?.components||[])if(component.type==='custom_name'||component.type==='lore')for(const value of component.type==='lore'?component.data:[component.data]){const text=plain(nbt.simplify(value));assert(!style.test(text),menu.label+' leaked presentation markup: '+text);labels++;}}
  const databases=[];for(const file of walk(path.join(result.root,'plugins/EssentialsDX')).filter(p=>p.endsWith('.sqlite'))){const db=new DatabaseSync(file,{readOnly:true});try{assert.equal(db.prepare('PRAGMA integrity_check').get().integrity_check,'ok');assert.deepEqual(db.prepare('PRAGMA foreign_key_check').all(),[]);const tables=db.prepare("SELECT name FROM sqlite_master WHERE type='table'").all().map(r=>r.name);
    if(tables.includes('edx_sales')){assert.equal(db.prepare("SELECT COUNT(*) n FROM edx_sales WHERE state NOT IN ('COMPLETE','CANCELLED')").get().n,0);assert.equal(db.prepare("SELECT COUNT(*) n FROM edx_sales WHERE state='COMPLETE'").get().n,1);assert.equal(Number(db.prepare("SELECT balance FROM edx_accounts WHERE name='DXAudit'").get().balance),300);
      const sale=db.prepare("SELECT s.player_id,s.amount,t.action,t.source_id,t.target_id,t.amount credit,t.successful FROM edx_sales s LEFT JOIN edx_transactions t ON t.id=s.id WHERE s.state='COMPLETE'").get();assert.equal(sale.action,'DEPOSIT');assert.equal(sale.successful,1);assert.equal(sale.source_id,sale.player_id);assert.equal(sale.target_id,sale.player_id);assert.equal(Number(sale.credit),Number(sale.amount));}
    databases.push(path.relative(result.root,file));}finally{db.close();}}
  const player=nbt.simplify((await nbt.parse(fs.readFileSync(path.join(result.root,'world/playerdata/80a81c62-b964-31eb-815b-a016c58cb9b2.dat')))).parsed);
  assert(!player.Inventory.some(i=>i.id==='minecraft:diamond'));assert(player.Inventory.some(i=>i.id==='minecraft:stone_sword'));
  // 1.21.11 persists worn armour in equipment.feet, not the ordinary Inventory list.
  assert.equal(player.equipment?.feet?.id,'minecraft:leather_boots');
  native.push({platform,port:result.port,root:result.root,menus:menus.length,labels,titleColours:'dark teal',databases,integrity:'ok',pendingSales:0,saleCredits:300,exitCode:0});
 }
 const summary={version:'0.3.0-SNAPSHOT',artifact:path.resolve(jar),sha256:sha,bytes:fs.statSync(jar).size,tests,suites:xmls.length,failures,errors,skipped,matchedBuildInputs:inputs,native,renderedClient:false,audioListened:false};fs.writeFileSync(path.join(folder,'final-verification.json'),JSON.stringify(summary,null,2));console.log(JSON.stringify(summary));
})().catch(error=>{console.error(error.stack);process.exitCode=1;});
