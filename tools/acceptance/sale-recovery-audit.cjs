// Synthetic staff-recovery acceptance only; it does not simulate a native inventory debit.
// prepare/finish require a stopped disposable fixture. Never use against a live server.
const fs = require('node:fs');
const path = require('node:path');
const net = require('node:net');
const crypto = require('node:crypto');
const assert = require('node:assert/strict');
const {DatabaseSync} = require('node:sqlite');

const [mode, platform, runId = ''] = process.argv.slice(2);
const ports = {paper: 25579, folia: 25580};
if (!ports[platform] || !['prepare', 'run', 'finish'].includes(mode))
  throw Error('Use prepare|run|finish paper|folia [run-id]');
if (runId && !/^[a-z][a-z0-9-]{0,31}$/.test(runId)) throw Error('Invalid run ID');
const root = path.join('C:/Users/ZenBook/.codex/tmp/edx-native-20260915', platform);
const database = path.join(root, 'plugins/EssentialsDX/data',
  platform === 'paper' ? 'economy.yml.sqlite' : 'economy.sqlite');
const evidence = path.resolve(__dirname, '../../private/build-20261005-sale-audit/native', runId);
const manifest = path.join(evidence, `${platform}-synthetic-manifest.json`);
const player = '350f43d8-fbab-30ea-bc53-56ce4e1a1338';
const emit = (event, value) => console.log(JSON.stringify({at: Date.now(), event, value}));

async function stopped() {
  await new Promise((resolve, reject) => {
    const socket = net.connect({host: '127.0.0.1', port: ports[platform]});
    socket.setTimeout(3000);
    socket.once('connect', () => { socket.destroy(); reject(Error('Stop the disposable fixture first')); });
    socket.once('timeout', () => { socket.destroy(); reject(Error('Cannot verify fixture is stopped')); });
    socket.once('error', error => error.code === 'ECONNREFUSED' ? resolve() : reject(error));
  });
}

async function prepare() {
  await stopped();
  if (fs.existsSync(manifest)) throw Error('Manifest exists; do not overwrite previous fixture evidence');
  const fixture = {eligible: crypto.randomUUID(), rejected: crypto.randomUUID(),
    pending: Array.from({length: 25}, () => crypto.randomUUID()),
    player, amount: '12.34'};
  const db = new DatabaseSync(database);
  try {
    assert.equal(db.prepare('SELECT balance FROM edx_accounts WHERE id=?').get(player).balance, '1000.00');
    assert.equal(db.prepare("SELECT COUNT(*) AS count FROM edx_sales WHERE state NOT IN ('COMPLETE','CANCELLED')").get().count, 0);
    db.exec('BEGIN IMMEDIATE');
    const insert = db.prepare('INSERT INTO edx_sales(id,player_id,player_name,items,amount,state,created_at) VALUES(?,?,?,?,?,?,?)');
    for (const id of fixture.pending)
      insert.run(id, player, 'DXRegion2', '# Synthetic pending listing fixture; no items removed\nitems: []\n',
        fixture.amount, 'PREPARED', Date.now());
    insert.run(fixture.eligible, player, 'DXRegion2',
      '# Synthetic staff-credit fixture; no native inventory debit\nitems: []\n',
      fixture.amount, 'ITEMS_SAVED', Date.now());
    insert.run(fixture.rejected, player, 'DXRegion2',
      '# Synthetic rejected-credit fixture; no native inventory debit\nitems: []\n',
      '1000000000000', 'ITEMS_SAVED', Date.now());
    fs.mkdirSync(evidence, {recursive: true});
    fs.writeFileSync(manifest, JSON.stringify(fixture, null, 2), {flag: 'wx'});
    db.exec('COMMIT');
    emit('PREPARED', {platform, pending: fixture.pending.length + 2,
      eligible: fixture.eligible, rejected: fixture.rejected});
  } finally { db.close(); }
}

async function run() {
  const fixture = JSON.parse(fs.readFileSync(manifest, 'utf8'));
  const deps = process.env.EDX_CLIENT_DEPENDENCIES;
  if (!deps) throw Error('Set EDX_CLIENT_DEPENDENCIES to disposable client dependencies');
  const mc = require(path.join(deps, 'minecraft-protocol'));
  const nbt = require(path.join(deps, 'prismarine-nbt'));
  const client = mc.createClient({host: '127.0.0.1', port: ports[platform], username: 'DXAudit',
    auth: 'offline', version: '1.21.11', clientSettings: {viewDistance: 2}});
  fs.mkdirSync(evidence, {recursive: true});
  const output = fs.createWriteStream(path.join(evidence, `${platform}-sale-audit.jsonl`), {flags: 'wx'});
  const messages = [];
  let ready = false, ended = false;
  const log = (event, value) => { output.write(JSON.stringify({at: Date.now(), event, value}) + '\n'); emit(event, value); };
  const text = value => typeof value === 'string' ? value : Array.isArray(value) ? value.map(text).join('')
    : value && typeof value === 'object' ? (value.text || value[''] || value.translate || '')
      + text(value.with || []) + text(value.extra || []) : '';
  const small = 'ᴀʙᴄᴅᴇꜰɢʜɪᴊᴋʟᴍɴᴏᴘǫʀꜱᴛᴜᴠᴡxʏᴢ', ascii = 'abcdefghijklmnopqrstuvwxyz';
  const fold = value => value.toLowerCase().replace(/[ᴀʙᴄᴅᴇꜰɢʜɪᴊᴋʟᴍɴᴏᴘǫʀꜱᴛᴜᴠᴡʏᴢ]/g,
    character => ascii[small.indexOf(character)]).replace(/ғ/g, 'f');
  const delay = milliseconds => new Promise(resolve => setTimeout(resolve, milliseconds));
  async function wait(test, label) {
    const started = Date.now();
    while (!test()) {
      if (ended || Date.now() - started > 30000) throw Error('Timeout: ' + label);
      await delay(25);
    }
  }
  client.on('position', packet => {
    client.write('teleport_confirm', {teleportId: packet.teleportId});
    if (!ready) client.write('player_loaded', {});
    ready = true;
  });
  client.on('chunk_batch_finished', () => client.write('chunk_batch_received', {chunksPerTick: 8}));
  client.on('system_chat', packet => {
    let value;
    try { value = nbt.simplify(packet.content); } catch { value = packet.content; }
    const message = fold(text(value)); messages.push(message); log('CHAT', message);
  });
  client.on('end', () => { ended = true; });
  client.on('error', error => log('ERROR', error.message));
  async function command(value, match) {
    const start = messages.length; log('COMMAND', value); client.chat(value);
    await wait(() => messages.slice(start).some(match), value); await delay(250);
  }
  try {
    await wait(() => ready && client.chat, 'login'); await delay(1500);
    await command('/edx storage pending', message => message.includes('page 1/2') && message.includes('27'));
    await command('/edx storage pending 2', message => message.includes('page 2/2') && message.includes('27'));
    await command('/edx storage pending 0', message => message.includes('positive whole number'));
    await command('/edx storage audit ' + fixture.eligible, message => message.includes('recovery actions') && message.includes('0'));
    await command('/edx storage recover ' + fixture.eligible + ' confirm', message => message.includes('first to review'));
    await command('/edx storage recover ' + fixture.eligible, message => message.includes('confirm within 60'));
    await command('/edx storage recover ' + fixture.eligible + ' confirm', message => message.includes('recovery credited'));
    await command('/edx storage audit ' + fixture.eligible, message => message.includes('applied') && message.includes('dxaudit'));
    const db = new DatabaseSync(database, {readOnly: true});
    try {
      assert.equal(db.prepare('SELECT state FROM edx_sales WHERE id=?').get(fixture.eligible).state, 'COMPLETE');
      assert.equal(db.prepare('SELECT successful FROM edx_transactions WHERE id=?').get(fixture.eligible).successful, 1);
      assert.equal(db.prepare('SELECT outcome FROM edx_sale_recovery_audit WHERE sale_id=?').get(fixture.eligible).outcome, 'APPLIED');
      assert.equal(db.prepare('SELECT COUNT(*) AS count FROM edx_sale_recovery_audit WHERE sale_id=?').get(fixture.eligible).count, 1);
      assert.equal(db.prepare('SELECT balance FROM edx_accounts WHERE id=?').get(player).balance, '1012.34');
    } finally { db.close(); }
    await command('/eco take DXRegion2 12.34', message => message.includes('1000.00'));
    await command('/edx storage recover ' + fixture.rejected,
      message => message.includes('confirm within 60'));
    await command('/edx storage recover ' + fixture.rejected + ' confirm',
      message => message.includes('recovery credit rejected') && message.includes('audited manual review'));
    await command('/edx storage audit ' + fixture.rejected,
      message => message.includes('credit_rejected') && message.includes('dxaudit'));
    const rejectedDb = new DatabaseSync(database, {readOnly: true});
    try {
      assert.equal(rejectedDb.prepare('SELECT state FROM edx_sales WHERE id=?').get(fixture.rejected).state, 'REVIEW');
      assert.equal(rejectedDb.prepare('SELECT successful FROM edx_transactions WHERE id=?').get(fixture.rejected).successful, 0);
      assert.equal(rejectedDb.prepare('SELECT outcome FROM edx_sale_recovery_audit WHERE sale_id=?').get(fixture.rejected).outcome,
        'CREDIT_REJECTED');
      assert.equal(rejectedDb.prepare('SELECT balance FROM edx_accounts WHERE id=?').get(player).balance, '1000.00');
    } finally { rejectedDb.close(); }
    log('PASS', {platform, synthetic: true, checks: ['full-pending-count', 'page-two', 'invalid-page',
      'confirmation-required', 'audited-credit', 'single-credit', 'balance-restored',
      'rejected-credit-audited', 'manual-review-visible']});
  } finally { client.end('sale audit acceptance complete'); await delay(500); output.end(); }
}

async function finish() {
  await stopped();
  const fixture = JSON.parse(fs.readFileSync(manifest, 'utf8'));
  const db = new DatabaseSync(database);
  try {
    assert.equal(db.prepare('SELECT state FROM edx_sales WHERE id=?').get(fixture.eligible).state, 'COMPLETE');
    assert.equal(db.prepare('SELECT state FROM edx_sales WHERE id=?').get(fixture.rejected).state, 'REVIEW');
    assert.equal(db.prepare('SELECT balance FROM edx_accounts WHERE id=?').get(player).balance, '1000.00');
    db.exec('BEGIN IMMEDIATE');
    const cancel = db.prepare("UPDATE edx_sales SET state='CANCELLED' WHERE id=? AND state='PREPARED'");
    for (const id of fixture.pending) assert.equal(cancel.run(id).changes, 1);
    // This synthetic row never removed items. Retain the rejected credit/audit,
    // but clear its test-only manual-review state so fixture diagnostics stay clean.
    assert.equal(db.prepare("UPDATE edx_sales SET state='CANCELLED' WHERE id=? AND player_id=? AND state='REVIEW'")
      .run(fixture.rejected, player).changes, 1);
    db.exec('COMMIT');
    assert.equal(db.prepare("SELECT COUNT(*) AS count FROM edx_sales WHERE state NOT IN ('COMPLETE','CANCELLED')").get().count, 0);
    emit('FINISHED', {platform, syntheticPendingRetainedAsCancelled: fixture.pending.length,
      syntheticRejectedRetainedAsCancelled: fixture.rejected});
  } finally { db.close(); }
}

(async () => { if (mode === 'prepare') await prepare(); else if (mode === 'run') await run(); else await finish(); })()
  .catch(error => { emit('FAIL', {message: error.message, stack: error.stack}); process.exitCode = 1; });
