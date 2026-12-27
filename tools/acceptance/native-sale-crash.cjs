// Fixed disposable localhost fixtures ONLY. The arm stage stays connected after
// acknowledged payment/sale; the operator force-stops ONLY that fixture's Java PID.
// This checks the acknowledged boundary, NOT every ambiguous inventory checkpoint.
const fs = require('node:fs'), path = require('node:path'), net = require('node:net');
const assert = require('node:assert/strict'), {DatabaseSync} = require('node:sqlite');
const [stage, platform] = process.argv.slice(2), ports = {paper: 25579, folia: 25580};
if (!ports[platform] || !['arm', 'checkpoint', 'verify'].includes(stage)) throw Error('Use arm|checkpoint|verify paper|folia');
const deps = process.env.EDX_CLIENT_DEPENDENCIES;
if (!deps) throw Error('Set EDX_CLIENT_DEPENDENCIES');
const mc = require(path.join(deps, 'minecraft-protocol')), nbt = require(path.join(deps, 'prismarine-nbt'));
const data = require(path.join(deps, 'minecraft-data'))('1.21.11');
const root = path.join('C:/Users/ZenBook/.codex/tmp/edx-native-20260915', platform);
const evidence = path.resolve(__dirname, '../../private/build-20261005-speeds/native');
fs.mkdirSync(evidence, {recursive: true});
const manifestPath = path.join(evidence, `${platform}-crash-manifest.json`);
if (stage === 'arm' && fs.existsSync(manifestPath)) throw Error('Keep earlier evidence; do not overwrite crash manifest');
const log = fs.createWriteStream(path.join(evidence, `${platform}-crash-${stage}-${Date.now()}.jsonl`), {flags: 'wx'});
const emit = (event, value) => { const line = JSON.stringify({at: Date.now(), event, value}); log.write(line + '\n'); console.log(line); };
const delay = ms => new Promise(resolve => setTimeout(resolve, ms));
const abc = 'abcdefghijklmnopqrstuvwxyz', caps = 'ᴀʙᴄᴅᴇꜰɢʜɪᴊᴋʟᴍɴᴏᴘǫʀsᴛᴜᴠᴡxʏᴢ';
const flatten = x => typeof x === 'string' ? x : Array.isArray(x) ? x.map(flatten).join('')
  : x && typeof x === 'object' ? (x.text || x[''] || '') + flatten(x.extra || []) + (x.translate || '') : '';
const fold = x => flatten(x).toLowerCase().replace(/[ᴀʙᴄᴅᴇꜰғɢʜɪᴊᴋʟᴍɴᴏᴘǫʀᴛᴜᴠᴡʏᴢ]/g, c => c === 'ғ' ? 'f' : abc[caps.indexOf(c)]);
function snapshot() {
  const database = platform === 'folia' ? 'economy.sqlite' : 'economy.yml.sqlite';
  const db = new DatabaseSync(path.join(root, 'plugins/EssentialsDX/data', database), {readOnly: true});
  try {
    assert.equal(db.prepare('PRAGMA integrity_check').get().integrity_check, 'ok');
    return {
      accounts: db.prepare('SELECT name,balance FROM edx_accounts WHERE name IN (?,?) ORDER BY name').all('DXRegion2', 'DXRegion3'),
      sales: db.prepare('SELECT id,state,amount,player_id FROM edx_sales ORDER BY id').all(),
      transactions: db.prepare('SELECT id,action,source_id,target_id,amount,successful FROM edx_transactions ORDER BY id').all()
    };
  } finally { db.close(); }
}
function balances(state, seller, recipient) {
  assert.deepEqual(state.accounts.map(account => [account.name, account.balance]), [['DXRegion2', seller], ['DXRegion3', recipient]]);
  assert(state.sales.every(sale => ['COMPLETE', 'CANCELLED'].includes(sale.state)), 'No unresolved sales in this fixture');
}
function committed(state, manifest) {
  balances(state, '1276.55', '1123.45');
  assert.equal(state.sales.length, manifest.previousSaleCount + 1);
  assert.deepEqual({...state.sales.find(sale => sale.id === manifest.sale.id)}, manifest.sale);
  for (const expected of manifest.transactions)
    assert.deepEqual({...state.transactions.find(transaction => transaction.id === expected.id)}, expected);
  assert.equal(state.transactions.length, manifest.previousTransactionCount + manifest.transactions.length);
}
const clients = [];
function connect(username) {
  const client = mc.createClient({host: '127.0.0.1', port: ports[platform], username, auth: 'offline',
    version: '1.21.11', clientSettings: {viewDistance: 2}});
  const state = {client, ready: false, ended: false, loading: true, messages: [], items: []}; clients.push(state);
  client.on('respawn', () => state.loading = true);
  client.on('position', packet => {
    client.write('teleport_confirm', {teleportId: packet.teleportId});
    if (state.loading) { client.write('player_loaded', {}); state.loading = false; }
    state.ready = true;
  });
  client.on('chunk_batch_finished', () => client.write('chunk_batch_received', {chunksPerTick: 8}));
  client.on('window_items', p => { if (p.windowId === 0) state.items = p.items; });
  client.on('set_slot', p => { if (p.windowId === 0) state.items[p.slot] = p.item; });
  client.on('set_player_inventory', p => { if (p.slotId >= 0 && p.slotId < 36) state.items[p.slotId < 9 ? p.slotId + 36 : p.slotId] = p.contents; });
  client.on('system_chat', p => {
    let raw; try { raw = nbt.simplify(p.content); } catch { raw = p.content; }
    const text = fold(raw); state.messages.push(text); emit('CHAT', {username, text});
  });
  client.on('error', failure => emit('CLIENT_ERROR', {username, message: failure.message}));
  client.on('end', reason => { state.ended = true; emit('END', {username, reason}); });
  return state;
}
async function wait(predicate, label, timeout = 30000) {
  const start = Date.now(); while (!predicate()) { if (Date.now() - start > timeout) throw Error('Timeout: ' + label); await delay(25); }
}
async function login(username) {
  const state = connect(username); await wait(() => {
    if (state.ended) throw Error(username + ' disconnected before login');
    return state.ready && state.client.chat;
  }, username + ' login', 90000);
  await delay(2000); return state;
}
async function command(state, text, match) {
  assert(!state.ended); const start = state.messages.length; emit('COMMAND', {text}); state.client.chat(text);
  await wait(() => state.messages.slice(start).some(match), text); await delay(150);
}
(async () => {
  if (stage === 'checkpoint') {
    await new Promise((resolve, reject) => {
      const socket = net.connect({host: '127.0.0.1', port: ports[platform]}); socket.setTimeout(3000);
      socket.once('connect', () => { socket.destroy(); reject(Error('Fixture must be stopped')); });
      socket.once('timeout', () => { socket.destroy(); reject(Error('Cannot establish stopped fixture')); });
      socket.once('error', e => e.code === 'ECONNREFUSED' ? resolve() : reject(e));
    });
    const manifest = JSON.parse(fs.readFileSync(manifestPath, 'utf8')); committed(snapshot(), manifest);
    const raw = fs.readFileSync(path.join(root, 'world/playerdata/350f43d8-fbab-30ea-bc53-56ce4e1a1338.dat'));
    const player = nbt.simplify((await nbt.parse(raw)).parsed); assert.deepEqual(player.Inventory, []);
    emit('PASS', {platform, stage, saleId: manifest.sale.id, nativeInventory: [], sqlIntegrity: 'ok'}); return;
  }
  const seller = await login('DXRegion2');
  if (stage === 'verify') {
    const manifest = JSON.parse(fs.readFileSync(manifestPath, 'utf8')); committed(snapshot(), manifest);
    assert(!seller.items.some(item => item?.itemCount), 'Sold native inventory did not return on restart');
    await command(seller, '/balance', text => text.includes("'s balance: $1276.55"));
    const recipient = await login('DXRegion3');
    await command(recipient, '/balance', text => text.includes("'s balance: $1123.45"));
    committed(snapshot(), manifest); // Login must not replay either acknowledged transaction.
    await command(recipient, '/pay DXRegion2 123.45', text => text.includes('paid') && text.includes('123.45'));
    await command(seller, '/eco take DXRegion2 400', text => text.includes('completed') && text.includes('1000.00'));
    balances(snapshot(), '1000.00', '1000.00');
    emit('PASS', {platform, stage, saleId: manifest.sale.id, checks: ['native-restart-no-item-duplication',
      'sale-credit-not-replayed', 'acknowledged-payment-preserved', 'fixture-balances-restored']}); return;
  }
  const before = snapshot(); balances(before, '1000.00', '1000.00');
  await command(seller, '/clear', text => text.includes('confirm'));
  await command(seller, '/clearinventory DXRegion2 confirm', text => text.includes('inventory cleared'));
  seller.client.write('held_item_slot', {slotId: 0}); await delay(100);
  seller.client.chat('/give DXRegion2 diamond 4');
  await wait(() => seller.items[36]?.itemId === data.itemsByName.diamond.id && seller.items[36]?.itemCount === 4, 'four diamonds');
  await command(seller, '/pay DXRegion3 123.45', text => text.includes('paid') && text.includes('123.45'));
  const start = seller.messages.length; seller.client.chat('/sell hand');
  await wait(() => seller.messages.slice(start).some(text => text.includes('sold') && text.includes('400.00')), 'sale acknowledgement');
  const acknowledgedAt = Date.now(), after = snapshot(); balances(after, '1276.55', '1123.45');
  const newSales = after.sales.filter(sale => !before.sales.some(previous => previous.id === sale.id));
  assert.equal(newSales.length, 1); assert.equal(newSales[0].state, 'COMPLETE'); assert.equal(Number(newSales[0].amount), 400);
  const transactions = after.transactions.filter(transaction => !before.transactions.some(previous => previous.id === transaction.id));
  assert.equal(transactions.length, 2); assert(transactions.every(transaction => transaction.successful === 1));
  assert.equal(transactions.filter(transaction => transaction.id === newSales[0].id && transaction.action === 'DEPOSIT').length, 1);
  const manifest = {platform, acknowledgedAt, previousSaleCount: before.sales.length,
    previousTransactionCount: before.transactions.length, sale: newSales[0], transactions};
  fs.writeFileSync(manifestPath, JSON.stringify(manifest, null, 2), {flag: 'wx'});
  emit('CRASH_READY', manifest);
  await wait(() => seller.ended, 'operator force-stop while client remains connected', 120000);
  emit('PASS', {platform, stage, saleId: manifest.sale.id, disconnectedAfterAcknowledgement: true});
})().catch(failure => { emit('FAIL', {message: failure.message, stack: failure.stack}); process.exitCode = 1; })
  .finally(async () => { clients.forEach(state => { if (!state.ended) state.client.end('crash acceptance complete'); }); await delay(500); log.end(); });
