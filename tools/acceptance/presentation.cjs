// Isolated loopback fixtures ONLY. Requires seeded test ranks and the DXAudit OP account.
// No live server address, credentials, or restart operation is accepted by this harness.
const path = require('node:path'), fs = require('node:fs'), assert = require('node:assert/strict');
const dependencies = process.env.EDX_CLIENT_DEPENDENCIES || path.resolve(__dirname, '../../.runtime-tests/client/node_modules');
const mc = require(path.join(dependencies, 'minecraft-protocol'));
const nbt = require(path.join(dependencies, 'prismarine-nbt'));
const data = require(path.join(dependencies, 'minecraft-data'))('1.21.11');
const port = Number(process.argv[2] || 25579);
if (![25579, 25580].includes(port)) throw Error('Disposable loopback ports only');
const logPath = path.join(__dirname, `presentation-${port}-${Date.now()}.jsonl`);
const log = fs.createWriteStream(logPath);
const clean = value => { try { return nbt.simplify(value); } catch { return value; } };
const plain = value => typeof value === 'string' ? value : Array.isArray(value) ? value.map(plain).join('')
  : value && typeof value === 'object' ? (value.text || value[''] || value.translate || '')
    + (value.with ? plain(value.with) : '') + (value.extra ? plain(value.extra) : '') : '';
const delay = ms => new Promise(resolve => setTimeout(resolve, ms));
const emit = (event, payload) => { const line = JSON.stringify({at: Date.now(), event, payload}, (_, v) => typeof v === 'bigint' ? String(v) : v); log.write(line + '\n'); if (!['ITEMS', 'CHAT'].includes(event)) console.log(line); };
const clients = [];
function connect(username) {
  const client = mc.createClient({host: '127.0.0.1', port, username, auth: 'offline', version: '1.21.11', clientSettings: {viewDistance: 2}});
  const s = {client, username, ready: false, ended: false, window: null, opens: 0, state: 0, items: [], titles: [], messages: [], sounds: 0}; clients.push(s);
  client.on('position', p => { client.write('teleport_confirm', {teleportId: p.teleportId}); if (!s.ready) { client.write('player_loaded', {}); s.ready = true; } });
  client.on('chunk_batch_finished', () => client.write('chunk_batch_received', {chunksPerTick: 8}));
  client.on('open_window', p => { s.window = p.windowId; s.opens++; s.items = []; emit('OPEN', {username, title: clean(p.windowTitle)}); });
  client.on('window_items', p => { if (p.windowId === s.window) { s.items = p.items; s.state = p.stateId; emit('ITEMS', p); } });
  client.on('set_slot', p => { if (p.windowId === s.window) { s.items[p.slot] = p.item; s.state = p.stateId; } });
  client.on('system_chat', p => { const raw = clean(p.content), text = plain(raw); s.messages.push(text); emit('CHAT', {username, text, raw}); });
  client.on('set_title_text', p => { const text = plain(clean(p.text)); s.titles.push(text); emit('TITLE', {username, text, raw: clean(p.text)}); });
  client.on('set_title_subtitle', p => emit('SUBTITLE', {username, raw: clean(p.text)}));
  client.on('sound_effect', () => s.sounds++);
  client.on('error', e => emit('ERROR', {username, message: e.message}));
  client.on('end', reason => { s.ended = true; emit('END', {username, reason}); });
  client.on('kick_disconnect', p => emit('KICK', clean(p)));
  return s;
}
async function wait(s, test, name) { const start = Date.now(); while (!test()) { if (s.ended || Date.now() - start > 20000) throw Error('Timeout: ' + name); await delay(50); } }
async function command(s, text) { emit('COMMAND', {username:s.username,text}); s.client.chat(text); await delay(650); }
async function close(s) { if (s.window !== null) { s.client.write('close_window', {windowId:s.window}); s.window = null; await delay(200); } }
async function open(s, text) { await close(s); const before=s.opens; await command(s,text); await wait(s,()=>s.opens>before && s.items.length>0,text); }
async function click(s, slot, mode=0) { s.client.write('window_click',{windowId:s.window,stateId:s.state,slot,mouseButton:0,mode,changedSlots:[],cursorItem:null}); await delay(650); }
const isItem = (s, slot, name) => s.items[slot]?.itemCount > 0 && data.items[s.items[slot].itemId]?.name === name;
(async () => {
  const admin=connect('DXAudit'); await wait(admin,()=>admin.ready && admin.client.chat,'admin login'); await delay(1800);
  const beforeMoney=admin.messages.length; await command(admin,'/eco set DXAudit 2.5k');
  await wait(admin,()=>admin.messages.slice(beforeMoney).some(t=>t.includes('2500.00')),'abbreviated economy adjustment');
  await open(admin,'/baltop'); await wait(admin,()=>admin.items.length>=90 && isItem(admin,53,'lime_dye'),'leaderboard snapshot');
  for (const slot of [10,12,14,16,28,30,32,34]) assert(isItem(admin,slot,'player_head'),'rank head at '+slot);
  for (const slot of [11,13,15,29,31,33]) assert(!admin.items[slot]?.itemCount,'spacious empty slot '+slot);
  assert(JSON.stringify(admin.items[10]).includes('Rank1'),'highest balance first');
  const firstOpens=admin.opens; await click(admin,10,1); assert.equal(admin.opens,firstOpens,'shift click does not navigate');
  await click(admin,53); await wait(admin,()=>admin.opens>firstOpens && admin.items.length>=90,'second rank page');
  assert(JSON.stringify(admin.items[10]).includes('Rank9'),'second page starts rank nine');
  assert(isItem(admin,45,'orange_dye'),'previous control');
  await click(admin,45); assert(JSON.stringify(admin.items[10]).includes('Rank1'),'previous returns to first page');
  await close(admin);
  const beforeChat=admin.messages.length; await command(admin,'/baltop chat');
  await wait(admin,()=>admin.messages.slice(beforeChat).some(t=>t.includes('Rank1')),'chat leaderboard alternative');
  const beforeTitle=admin.titles.length; await command(admin,'/announcement Weekend Event | Meet at spawn');
  await wait(admin,()=>admin.titles.slice(beforeTitle).some(t=>t.includes('Weekend Event')),'staff announcement title');
  const beforeCountdown=admin.titles.length; await command(admin,'/countdown 3');
  await wait(admin,()=>admin.titles.slice(beforeCountdown).includes('0'),'countdown zero');
  assert.deepEqual(admin.titles.slice(beforeCountdown).filter(t=>/^\d+$/.test(t)),['3','2','1','0']);
  await delay(1500); await command(admin,'/countdown 20'); await command(admin,'/countdown cancel');
  const afterCancel=admin.titles.length; await delay(2200); assert.equal(admin.titles.length,afterCancel,'cancel stops subsequent titles');
  await open(admin,'/edx setup'); await click(admin,16);
  for (let page=0;page<4;page++) {
    assert(admin.items.length>=90,'setup page rendered');
    emit('SETUP_PAGE',{page:page+1, cards:admin.items.slice(0,54).filter(i=>i?.itemCount>0).length});
    if(page<3) { assert(isItem(admin,53,'lime_dye'),'next modules button'); await click(admin,53); }
  }
  await close(admin);
  const novice=connect('DXNoPerm'); await wait(novice,()=>novice.ready && novice.client.chat,'non-op login'); await delay(1800);
  await close(novice); const initialNoviceOpens = novice.opens; // An automatic first-join welcome screen is legitimate.
  for(const cmd of ['/baltop','/announcement Unauthorized','/countdown 1','/kit','/home','/heal']) {
    const before=novice.messages.length, titles=admin.titles.length;
    await command(novice,cmd); await wait(novice,()=>novice.messages.length>before,'permission denial '+cmd);
    assert(novice.messages.slice(before).some(t=>/permission|ᴘᴇʀᴍɪssɪᴏɴ|command\.unknown\.command|commands\.generic\.unknown|Unknown command/i.test(t)), 'explicit denial or hidden command for '+cmd);
    assert.equal(novice.opens,initialNoviceOpens,'unprivileged command opened no inventory');
    assert.equal(admin.titles.length,titles,'unprivileged command broadcast nothing');
  }
  assert(admin.sounds>0,'configured sound packets were received');
  emit('PASS',{checks:['money-suffix','ranking-layout','offline-ranking-order','pagination','shift-click-lock','chat-fallback','announcement-title','countdown-3-to-0','cancel','setup-all-module-pages','six-non-op-denials','sound-packets'],sounds:admin.sounds,logPath});
})().catch(e=>{emit('FAIL',{message:e.message,stack:e.stack});process.exitCode=1;}).finally(async()=>{clients.forEach(s=>s.client.end('presentation QA complete'));await delay(500);log.end();});
