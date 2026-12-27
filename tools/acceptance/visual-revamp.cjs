// Native protocol verification of fresh, disposable menus; NEVER a rendered screenshot claim.
const fs=require('node:fs'),path=require('node:path'),assert=require('node:assert/strict');
const [platform,portText,folder]=process.argv.slice(2),port=Number(portText),ports={paper:25586,folia:25587,purpur:25588,spigot:25589};assert.equal(port,ports[platform]);
const deps=process.env.EDX_CLIENT_DEPENDENCIES;assert(deps);const mc=require(path.join(deps,'minecraft-protocol')),nbt=require(path.join(deps,'prismarine-nbt')),data=require(path.join(deps,'minecraft-data'))('1.21.11');
const chars='ᴀʙᴄᴅᴇꜰɢʜɪᴊᴋʟᴍɴᴏᴘǫʀꜱᴛᴜᴠᴡxʏᴢ',abc='abcdefghijklmnopqrstuvwxyz';
const plain=x=>typeof x==='string'?x:Array.isArray(x)?x.map(plain).join(''):x&&typeof x==='object'?(x.text||x['']||x.translate||'')+plain(x.extra||[]):'';
const fold=x=>plain(x).toLowerCase().replace(/[ᴀʙᴄᴅᴇꜰɢʜɪᴊᴋʟᴍɴᴏᴘǫʀꜱᴛᴜᴠᴡʏᴢ]/g,c=>abc[chars.indexOf(c)]).replace(/ғ/g,'f');
const stringify=x=>JSON.stringify(x,(_,v)=>typeof v==='bigint'?String(v):v),emit=(event,value)=>console.log(stringify({event,value,at:Date.now()})),sleep=ms=>new Promise(r=>setTimeout(r,ms));
const clients=[],captures=[],capturePath=path.join(folder,platform+'-menus-'+Date.now()+'.json');
async function wait(test,label,ms=30000){const start=Date.now();while(!test()){assert(Date.now()-start<ms,'Timeout '+label);await sleep(75);}}
function capture(s,label){assert(s.window!==null);const top=s.items.length-36;assert(top>=1);const entry={label,title:s.title,slots:top,items:s.items.slice(0,top).map((item,slot)=>({slot,material:item?.itemCount>0?data.items[item.itemId]?.name:null,item}))};captures.push(entry);emit('MENU',{label,title:plain(s.title),slots:top,occupied:entry.items.filter(x=>x.material).map(x=>({slot:x.slot,material:x.material}))});return entry;}
async function login(name){const c=mc.createClient({host:'127.0.0.1',port,username:name,auth:'offline',version:'1.21.11',clientSettings:{viewDistance:2}}),s={name,c,window:null,opens:0,items:[],state:0,ready:false,loading:true,health:0,messages:[],ended:false};clients.push(s);
 c.on('position',p=>{c.write('teleport_confirm',{teleportId:p.teleportId});if(s.loading){c.write('player_loaded',{});s.loading=false;}s.ready=true;});c.on('respawn',()=>s.loading=true);c.on('update_health',p=>s.health=p.health);c.on('chunk_batch_finished',()=>c.write('chunk_batch_received',{chunksPerTick:8}));
 c.on('system_chat',p=>{const text=fold(nbt.simplify(p.content));s.messages.push(text);emit('CHAT',{name,text});});c.on('open_window',p=>{s.window=p.windowId;s.opens++;s.items=[];s.title=nbt.simplify(p.windowTitle);});c.on('close_window',()=>s.window=null);
 c.on('window_items',p=>{if(p.windowId===s.window){s.items=p.items;s.state=p.stateId;}});c.on('set_slot',p=>{if(p.windowId===s.window){s.items[p.slot]=p.item;s.state=p.stateId;}});c.on('error',e=>{emit('CLIENT_ERROR',e.message);process.exitCode=1;});c.on('end',()=>s.ended=true);
 await wait(()=>s.ready&&s.health>0,name+' living',60000);
 // First-join welcome is deliberately delayed. Wait for that actual view before
 // closing it; otherwise its later arrival can be mistaken for a denied command.
 await wait(()=>s.window!==null&&s.items.length>36,name+' welcome');capture(s,name+' welcome');close(s);await sleep(250);return s;}
function close(s){if(s.window!==null){s.c.write('close_window',{windowId:s.window});s.window=null;}}
async function command(s,text,predicate){const wasOpen=s.window!==null;close(s);
 // Model a real client's separate close/chat frames, not two back-to-back
 // packets that can retire the newly opened view on different server schedulers.
 if(wasOpen)await sleep(150);
 const from=s.messages.length;s.c.chat(text);emit('COMMAND',{name:s.name,text});if(predicate)await wait(()=>s.messages.slice(from).some(predicate),text);await sleep(1100);}
const readyMenu=s=>s.window!==null&&s.items.length>36&&!fold(s.title).includes('loading');
async function open(s,text,label){const before=s.opens;await command(s,text);await wait(()=>s.opens>before&&readyMenu(s),text);return capture(s,label);}
function click(s,slot,button=0,repeat=1){assert(s.window!==null);emit('CLICK',{name:s.name,window:s.window,state:s.state,slot,button,repeat});for(let i=0;i<repeat;i++)s.c.write('window_click',{windowId:s.window,stateId:s.state,slot,mouseButton:button,mode:0,changedSlots:[],cursorItem:null});}
async function navigate(s,slot,label,button=0){const before=s.opens;click(s,slot,button);await wait(()=>s.opens>before&&readyMenu(s),label);await sleep(250);return capture(s,label);}
const card=(s,text)=>s.items.slice(0,s.items.length-36).findIndex(i=>i?.itemCount>0&&fold(stringify(i)).includes(text));
(async()=>{const admin=await login('DXAudit'),target=await login('DXRegion2'),unprivileged=await login('DXNoPerm');
 for(const cmd of ['homes','kits','rtp','essentialsdx admin']){await command(unprivileged,'/essentialsdx:'+cmd,t=>t.includes('permission')||t.includes('access locked')||t.includes('command.unknown.command'));assert.equal(unprivileged.window,null);}
 let menu=await open(admin,'/essentialsdx:homes','homes-empty');assert.equal(menu.slots,36);assert.equal(menu.items[11].material,'gray_bed');assert.equal(menu.items[20].material,'lime_dye');
 await navigate(admin,20,'home-set-review');let from=admin.messages.length;click(admin,15);await wait(()=>admin.messages.slice(from).some(t=>t.includes(' saved')),'home saved');
 menu=await open(admin,'/essentialsdx:homes','homes-saved');assert.equal(menu.items[11].material,'cyan_bed');await navigate(admin,11,'home-options',1);await navigate(admin,15,'home-delete-review');assert.equal(data.items[admin.items[15].itemId].name,'red_dye');await navigate(admin,11,'home-cancelled');
 await command(admin,'/essentialsdx:setwarp visual_plaza',t=>t.includes(' saved'));menu=await open(admin,'/essentialsdx:warps','warps');assert.equal(menu.items[10].material,'lodestone');assert.equal(menu.items[4].material,'compass');
 menu=await open(admin,'/essentialsdx:rtp','rtp-dimensions');for(const [slot,material]of [[20,'grass_block'],[22,'netherrack'],[24,'end_stone']])assert.equal(menu.items[slot].material,material);
 await open(admin,'/essentialsdx:tpa','tpa-player-selector');let slot=card(admin,'dxregion2');assert(slot>=0);from=admin.messages.length;click(admin,slot,0,5);await wait(()=>admin.messages.slice(from).some(t=>t.includes('request sent')),'one TPA request');await sleep(700);assert.equal(admin.messages.slice(from).filter(t=>t.includes('request sent')).length,1);
 await open(target,'/essentialsdx:tpaccept','tpa-incoming');slot=card(target,'dxaudit');assert(slot>=0);from=target.messages.length;click(target,slot,1);await wait(()=>target.messages.slice(from).some(t=>t.includes('request denied')),'deny request');
 await open(admin,'/essentialsdx:tpahere','tpahere-player-selector');slot=card(admin,'dxregion2');assert(fold(stringify(admin.items[slot])).includes('to you'));
 await open(admin,'/essentialsdx:kits','kits');await navigate(admin,13,'kit-preview-first');assert.equal(data.items[admin.items[49].itemId].name,'lime_dye');await navigate(admin,49,'kit-claim-review');from=admin.messages.length;click(admin,51,0,5);await wait(()=>admin.messages.slice(from).some(t=>t.includes('claimed')||t.includes('delivered')),'kit granted');
 await open(admin,'/essentialsdx:kit edit visual_studio','kit-editor');await navigate(admin,48,'kit-settings');await navigate(admin,49,'kit-editor-return');
 await open(admin,'/essentialsdx:kit save visual_capture','kit-save-review');
 await command(admin,'/essentialsdx:item diamond 3');await open(admin,'/essentialsdx:sell','sell-empty');slot=admin.items.findIndex((i,index)=>index>=54&&i?.itemCount>0&&data.items[i.itemId]?.name==='diamond');assert(slot>=54);click(admin,slot);await sleep(600);capture(admin,'sell-selected');from=admin.messages.length;click(admin,48,0,5);await wait(()=>admin.messages.slice(from).some(t=>t.includes('sold')),'sale committed');
 await open(admin,'/essentialsdx:baltop','balance-top');await open(admin,'/essentialsdx:help','help-topics');await navigate(admin,19,'help-travel');
 await open(admin,'/essentialsdx:punish DXRegion2','punish-categories');await navigate(admin,19,'punish-chat-reasons');await navigate(admin,10,'punish-final-review');
 await open(admin,'/essentialsdx:history DXRegion2','history-empty');await open(admin,'/essentialsdx:warnings DXRegion2','warnings-empty');
 await command(admin,'/essentialsdx:report DXRegion2 Visual regression report for case desk',t=>t.includes('report saved'));await open(admin,'/essentialsdx:cases','case-desk');await navigate(admin,11,'case-detail');await navigate(admin,14,'case-evidence-reader');await navigate(admin,48,'case-reader-back');await navigate(admin,22,'case-audit');await navigate(admin,48,'case-audit-back');
 from=admin.messages.length;click(admin,29);await wait(()=>admin.messages.slice(from).some(t=>t.includes('case input')),'case note prompt');
 const beforeReview=admin.opens;admin.c.chat('Visual review note - do not apply');
 await wait(()=>admin.opens>beforeReview&&admin.items.length>36,'case note review');capture(admin,'case-edit-review');
 await navigate(admin,47,'case-edit-cancel'); // No proposed edit is committed.
 await open(admin,'/edx admin','admin-modules');await navigate(admin,10,'admin-module-review');await navigate(admin,32,'admin-module-cancel');
 await open(admin,'/edx setup','owner-setup');await navigate(admin,20,'owner-appearance');await navigate(admin,31,'owner-theme-draft-review');
 for(const station of ['craft','anvil','grindstone','smithingtable','loom','enchantingtable'])await open(admin,'/essentialsdx:'+station,'workstation-'+station);
 close(admin);await command(admin,'/essentialsdx:motd');await command(admin,'/essentialsdx:rules');await command(admin,'/essentialsdx:balance');
 assert(captures.length>=30);fs.writeFileSync(capturePath,stringify(captures),{flag:'wx'});emit('PASS',{platform,menus:captures.length,menusFile:path.basename(capturePath),nonOpDenied:true,scope:'Native contents and click behaviour only; no rendered-client/audio certification'});
})().catch(error=>{fs.writeFileSync(path.join(folder,platform+'-partial-'+Date.now()+'.json'),stringify(captures),{flag:'wx'});emit('FAIL',{message:error.message,stack:error.stack});process.exitCode=1;}).finally(async()=>{for(const s of clients)if(!s.ended)s.c.end('visual regression complete');await sleep(500);});
