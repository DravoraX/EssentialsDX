// Read-only inventory from the passing ACTUAL command-installer test, not source-regex guesses.
const fs=require('node:fs'),path=require('node:path'),assert=require('node:assert/strict');
const root=path.resolve(__dirname,'../..');
const compact=process.argv[2]==='--compact';
const file=(compact?process.argv[3]:process.argv[2])||path.join(root,'private/acceptance-20261016-command-coverage/final-test-results/TEST-com.dravorax.essentialsdx.command.CommandInstallationCoverageTest.xml');
const xml=fs.readFileSync(file,'utf8'),header=xml.match(/<testsuite\b([^>]+)>/)[1];
const attributes=Object.fromEntries([...header.matchAll(/([\w-]+)="([^"]*)"/g)].map(m=>[m[1],m[2]]));
assert.equal(attributes.name,'com.dravorax.essentialsdx.command.CommandInstallationCoverageTest');
for(const key of ['failures','errors','skipped'])assert.equal(Number(attributes[key]),0,'Do not publish a failing/incomplete router matrix');
assert.equal(Number(attributes.tests),466);
const modules=Object.fromEntries([...fs.readFileSync(path.join(root,'src/main/java/com/dravorax/essentialsdx/module/ModuleManager.java'),'utf8')
  .matchAll(/([A-Z_]+)\("(modules\/[^"\n]+)"\)/g)].map(m=>[m[1],m[2]]));
function javaFiles(folder){return fs.readdirSync(folder,{withFileTypes:true}).flatMap(e=>e.isDirectory()?javaFiles(path.join(folder,e.name)):e.name.endsWith('.java')?[path.join(folder,e.name)]:[]);}
const main=javaFiles(path.join(root,'src/main/java'));
const featureTests={
  AccessController:['access/AccessControllerTest.java','access/AccessRepositoryTest.java'],
  AdminCommands:['command/PermissionInspectorTest.java','command/AdminSaleCancellationTest.java','command/AdminDiscordDiagnosticsTest.java'],
  DestinationCommands:['command/DurableDestinationCommandsTest.java','command/DestinationRtpCommandsTest.java','command/HomeSubcommandsTest.java','menu/HomeMenuControllerTest.java'],
  TpaCommands:['command/TpaAutoCommandsTest.java','tpa/DefaultTpaServiceTest.java'],
  UtilityCommands:['command/TargetPermissionsTest.java','command/OwnerPermissionsTest.java'],
  SpeedCommands:['command/SpeedCommandsTest.java'],
  ItemCommands:[], MessagingCommands:[], PlayerCommands:[], HubCommands:[], NetworkCommands:[],
  EconomyCommands:['command/EconomyCommandsTest.java','economy/SqlSaleCoordinatorTest.java','economy/SqlSaleRecoveryMatrixTest.java'],
  WorkstationCommands:['command/WorkstationCommandsTest.java'],
  KitMenuController:['menu/KitMenuControllerTest.java','kits/KitServiceTest.java','kits/KitCommandRewardsTest.java'],
  ModerationCommands:['moderation/PunishmentServiceTest.java','moderation/HistoryClearServiceTest.java','menu/HistoryMenuControllerTest.java'],
  NicknameCommands:['command/RealNameCommandsTest.java','command/NicknameDurableCommandsTest.java','command/DeferredStaffCommandsTest.java'],
  StaffCommands:['command/DeferredStaffCommandsTest.java','command/StaffCommandsTest.java'],
  CaseCommands:['command/CaseCommandsTest.java','menu/CaseMenuControllerTest.java'],
  AfkManager:['afk/AfkManagerTest.java'], CountdownService:['command/CountdownServiceTest.java'],
  AnnouncementManager:['announcement/AnnouncementManagerTest.java']
};
const old=(document,commands)=>({document:'docs/'+document,commands:commands.split(' ')});
const historical=[
  old('DEVELOPMENT_VERIFICATION_2026-10-15_STAFF_ACTIONS.md','glow sudo inspect balance pay eco sell home sethome delhome workbench anvil grindstone smithingtable loom enchantingtable'),
  old('DEVELOPMENT_VERIFICATION_2026-10-15_FILE_DURABILITY.md','home homes sethome delhome renamehome nick'),
  old('DEVELOPMENT_VERIFICATION_2026-10-15_RECOVERY_MATRIX.md','sell'),
  old('DEVELOPMENT_VERIFICATION_2026-10-15_RELIABILITY.md','rtp'),
  old('DEVELOPMENT_VERIFICATION_2026-10-05_SPEEDS.md','speed walkspeed flyspeed'),
  old('DEVELOPMENT_VERIFICATION_2026-10-05_CASES.md','cases report history clearhistory'),
  old('MODULES_RELEASE.md','kit kits')
];
const commands=[...xml.matchAll(/EDX_COMMAND_ROW\t([^\r\n<]+)/g)].map(match=>{
  const [name,permission,module,aliases,handler]=match[1].split('\t');
  assert.match(name,/^[a-z0-9]+$/);assert.match(permission,/^essentialsdx\.[a-z0-9.]+$/);
  const type=handler.split('.')[0],sources=main.filter(f=>path.basename(f)===type+'.java');assert.equal(sources.length,1,handler);
  const tests=(featureTests[type]||[]).map(f=>'src/test/java/com/dravorax/essentialsdx/'+f);
  for(const f of tests)assert(fs.existsSync(path.join(root,f)),`Review the inventory's exact evidence reference: ${f}`);
  return {command:name,aliases:aliases?aliases.split(','):[],permission,module,configuration:module==='CORE'?null:modules[module],
    handler,source:path.relative(root,sources[0]).replaceAll('\\','/'),router:{authorizedRoute:'PASS',missingPermission:'PASS',
      disabledModule:module==='CORE'?'NOT_APPLICABLE':'PASS',disabledCommand:module==='CORE'?'NOT_APPLICABLE':'PASS',aliasesAndNamespace:'PASS'},
    implementationTestReferences:tests,historicalScopedEvidence:historical.filter(e=>e.commands.includes(name)).map(e=>e.document),
    featureAcceptance:'NOT_CERTIFIED_BY_ROUTER_TEST'};
}).sort((a,b)=>a.command.localeCompare(b.command));
assert.equal(commands.length,117);assert.equal(new Set(commands.map(c=>c.command)).size,117);
const contract=Object.fromEntries(fs.readFileSync(path.join(root,'src/test/resources/command-bindings-0.2.15.properties'),'utf8')
  .split(/\r?\n/).filter(line=>line&&!line.startsWith('#')).map(line=>{const at=line.indexOf('=');return [line.slice(0,at),line.slice(at+1).split('|')];}));
assert.equal(Object.keys(contract).length,117);
for(const c of commands)assert.deepEqual([c.permission,c.module,c.handler,c.aliases.join(',')],contract[c.command],'Reviewed binding contract mismatch: '+c.command);
const gui=(name,controller,tests,actions)=>({name,source:'src/main/java/com/dravorax/essentialsdx/menu/'+controller+'.java',
  testReferences:tests.map(t=>'src/test/java/com/dravorax/essentialsdx/menu/'+t+'.java'),requiredActions:actions,fullAcceptance:'OPEN'});
const guis=[
  gui('Homes','HomeMenuController',['HomeMenuControllerTest','HomeMenuLayoutTest'],['open','set/delete/rename confirmations','pagination/limits','revocation/stale/disconnect']),
  gui('Warps','MenuController',[],['list/page','warp selection','permission/disabled/stale destination']),
  gui('RTP destinations','MenuController',[],['configured dimensions','selection/countdown/cancel','disabled/revoked/destination failure']),
  gui('TPA requests','MenuController',[],['list','accept/deny exact request','expired/replaced/revoked request']),
  gui('Kits','KitMenuController',['KitMenuControllerTest'],['list/preview','capture/editor/save','claim/overflow/auto-equip','upgrade/reward','revocation/full inventory/rapid clicks']),
  gui('Punishments','PunishMenuController',[],['categories/reasons','escalation/evidence','final confirmation','role/duration/rank/revocation']),
  gui('History','HistoryMenuController',['HistoryMenuControllerTest'],['cards/pages/filter','record details','closed/permission changed']),
  gui('Cases','CaseMenuController',['CaseMenuControllerTest'],['filters/pages','assignment/evidence/appeal/status','confirmation','revoked/stale/duplicate/retired reply']),
  gui('Balance leaderboard','BalanceTopMenuController',['BalanceTopMenuControllerTest'],['async load','permission/disable/close before reply']),
  gui('Administration','AdminMenuController',[],['module toggles','disk preview/validation/confirmation','restart notices','conflict/revocation']),
  gui('Setup wizard','SetupMenuController',['SetupMenuControllerTest'],['spawn/RTP/economy/modules/appearance','review/apply','configuration and spawn conflicts']),
  gui('Help','HelpMenuController',[],['permission-filtered categories','commands/pages','disabled feature/command']),
  gui('Welcome','WelcomeMenuController',[],['first join','tutorial actions','navigation/permissions']),
  gui('Sell selection','SellMenuController',['SellSelectionTest','SellMenuLayoutTest'],['select/previews/quote','confirm/cancel','native inventory retained','duplicate/revocation/disconnect/storage failure'])
];
for(const g of guis)for(const f of [g.source,...g.testReferences])assert(fs.existsSync(path.join(root,f)),f);
for(const e of historical)assert(fs.existsSync(path.join(root,e.document)),e.document);
const result={version:'0.2.15-SNAPSHOT',date:'2026-10-16',scope:'Actual binding/shared-gate coverage; not all feature-success or rendered-GUI acceptance',
  routerCases:466,canonicalCommands:commands.length,uniqueAliases:new Set(commands.flatMap(c=>c.aliases)).size,commands,guis};
console.log(JSON.stringify(compact?{...result,commands:commands.map(c=>[c.command,c.permission,c.module,c.aliases,c.handler]),modules,featureTests,historical,
  sourceFiles:Object.fromEntries(commands.map(c=>[c.handler.split('.')[0],c.source]))}:result));
