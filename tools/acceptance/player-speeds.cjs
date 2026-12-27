// Disposable localhost fixtures only. Protocol/SQL checks, not rendered-client or real LuckPerms acceptance.
const fs = require('node:fs'), path = require('node:path'), assert = require('node:assert/strict');
const crypto = require('node:crypto');
const {DatabaseSync} = require('node:sqlite');
const [stage, platform] = process.argv.slice(2);
const ports = {paper: 25579, folia: 25580, spigot: 25583, purpur: 25584};
if (!ports[platform] || !['write', 'restart'].includes(stage)) throw Error('Use write|restart paper|folia|spigot|purpur');
const deps = process.env.EDX_CLIENT_DEPENDENCIES;
if (!deps) throw Error('Set EDX_CLIENT_DEPENDENCIES');
const mc = require(path.join(deps, 'minecraft-protocol')), nbt = require(path.join(deps, 'prismarine-nbt'));
const root = path.join('C:/Users/ZenBook/.codex/tmp/edx-native-20260915', platform);
const evidence = path.resolve(__dirname, '../../private/build-20261005-speeds/native');
fs.mkdirSync(evidence, {recursive: true});
const log = fs.createWriteStream(path.join(evidence, `${platform}-${stage}-${Date.now()}.jsonl`), {flags: 'wx'});
const emit = (event, value) => { const line = JSON.stringify({at: Date.now(), event, value}); log.write(line + '\n'); console.log(line); };
const delay = ms => new Promise(resolve => setTimeout(resolve, ms));
const caps = 'ᴀʙᴄᴅᴇꜰɢʜɪᴊᴋʟᴍɴᴏᴘǫʀꜱᴛᴜᴠᴡxʏᴢ', abc = 'abcdefghijklmnopqrstuvwxyz';
const normalize = text => text.toLowerCase().replace(/[ᴀʙᴄᴅᴇꜰɢʜɪᴊᴋʟᴍɴᴏᴘǫʀꜱᴛᴜᴠᴡʏᴢ]/g, c => abc[caps.indexOf(c)]).replace(/ғ/g, 'f');
const plain = value => typeof value === 'string' ? value : Array.isArray(value) ? value.map(plain).join('')
  : value && typeof value === 'object' ? (value.text || value[''] || '') + plain(value.extra || []) + (value.translate || '') : '';
const clients = [];
const ids = {DXAudit: '80a81c62-b964-31eb-815b-a016c58cb9b2', DXRegion1: 'd4764133-9715-3d8d-b788-e52457996077'};
const guestUuid = crypto.createHash('md5').update('OfflinePlayer:DXNoPerm').digest();
guestUuid[6] = (guestUuid[6] & 15) | 48; guestUuid[8] = (guestUuid[8] & 63) | 128;
ids.DXNoPerm = guestUuid.toString('hex').replace(/(.{8})(.{4})(.{4})(.{4})(.{12})/, '$1-$2-$3-$4-$5');
function row(username) {
  const db = new DatabaseSync(path.join(root, 'plugins/EssentialsDX/modules/utility/data/speeds.sqlite'), {readOnly: true});
  try { return db.prepare('SELECT walk,fly FROM player_speeds WHERE player=?').get(ids[username]); }
  finally { db.close(); }
}
function connect(username) {
  const client = mc.createClient({host: '127.0.0.1', port: ports[platform], username, auth: 'offline',
    version: '1.21.11', clientSettings: {viewDistance: 2}});
  const state = {client, username, messages: [], ready: false, ended: false, abilities: null, position: null, loading: true};
  clients.push(state);
  client.on('respawn', () => state.loading = true);
  client.on('position', packet => {
    client.write('teleport_confirm', {teleportId: packet.teleportId});
    if (state.loading) { client.write('player_loaded', {}); state.loading = false; }
    state.position = {x: packet.x, y: packet.y, z: packet.z}; state.ready = true;
  });
  client.on('chunk_batch_finished', () => client.write('chunk_batch_received', {chunksPerTick: 8}));
  client.on('abilities', packet => { state.abilities = packet; emit('ABILITIES', {username, ...packet}); });
  client.on('system_chat', packet => {
    let text; try { text = nbt.simplify(packet.content); } catch { text = packet.content; }
    text = normalize(plain(text)); state.messages.push(text); emit('CHAT', {username, text});
  });
  client.on('error', failure => emit('ERROR', {username, message: failure.message}));
  client.on('end', reason => { state.ended = true; emit('END', {username, reason}); });
  return state;
}
async function wait(predicate, label, timeout = 30000) {
  const start = Date.now();
  while (!predicate()) { if (Date.now() - start > timeout) throw Error('Timeout: ' + label); await delay(50); }
}
async function login(username) {
  const state = connect(username);
  await wait(() => {
    if (state.ended) throw Error(username + ' disconnected before login');
    return state.ready && state.abilities && state.client.chat;
  }, username + ' login', 90000);
  await delay(2000); return state;
}
async function command(state, text, match) {
  assert(!state.ended); const start = state.messages.length; emit('COMMAND', {username: state.username, text});
  state.client.chat(text);
  await wait(() => state.messages.slice(start).some(match), text); await delay(300);
  return state.messages.slice(start).join('\n');
}
function speed(state, walking, flying) {
  // CraftPlayer divides Bukkit speed by two when writing native abilities.
  assert(Math.abs(state.abilities.walkingSpeed - walking / 20) < 0.00001, 'walking abilities speed');
  assert(Math.abs(state.abilities.flyingSpeed - flying / 20) < 0.00001, 'flight abilities speed');
}
(async () => {
  let actor = await login('DXAudit');
  if (stage === 'restart') {
    assert.deepEqual({...row('DXAudit')}, {walk: 4, fly: 3}); speed(actor, 4, 3);
    await command(actor, '/walkspeed reset', text => text.includes('walk speed set to 2'));
    assert.deepEqual({...row('DXAudit')}, {walk: null, fly: 3});
    await command(actor, '/flyspeed reset', text => text.includes('flight speed set to 1'));
    assert.equal(row('DXAudit'), undefined); speed(actor, 2, 1);
    emit('PASS', {platform, stage, checks: ['full-server-restart-restore', 'independent-reset', 'row-deleted', 'vanilla-defaults']});
    return;
  }
  assert.equal(row('DXAudit'), undefined, 'Disposable actor starts without a speed preference');
  const flags = actor.abilities.flags;
  await command(actor, '/walkspeed 4', text => text.includes('walk speed set to 4'));
  assert.deepEqual({...row('DXAudit')}, {walk: 4, fly: null});
  await command(actor, '/flyspeed 3', text => text.includes('flight speed set to 3'));
  assert.deepEqual({...row('DXAudit')}, {walk: 4, fly: 3}); speed(actor, 4, 3);
  assert.equal(actor.abilities.flags, flags, 'Speed commands did not grant flight or change game mode');
  await command(actor, '/walkspeed 0', text => text.includes('walkspeed') && text.includes('1-10'));
  assert.deepEqual({...row('DXAudit')}, {walk: 4, fly: 3});
  const target = await login('DXRegion1'); assert.equal(row('DXRegion1'), undefined);
  emit('OWNER_FIXTURE', {actorPosition: actor.position, targetPosition: target.position});
  await command(actor, '/walkspeed 5 DXRegion1', text => text.includes('walk speed set to 5 for dxregion1'));
  await wait(() => Math.abs(target.abilities.walkingSpeed - .25) < .00001, 'other target speed');
  assert.equal(row('DXRegion1').walk, 5);
  await command(actor, '/walkspeed reset DXRegion1', text => text.includes('walk speed set to 2 for dxregion1'));
  assert.equal(row('DXRegion1'), undefined);
  let guest = await login('DXNoPerm');
  for (const text of ['/walkspeed 9', '/flyspeed 9', '/speed 9'])
    await command(guest, text, value => value.includes('permission') || value.includes('command.unknown.command'));
  const report = await command(actor, '/edx permissions check DXNoPerm flyspeed others', text => text.includes('speed feature enabled'));
  assert(report.includes('essentialsdx.command.flyspeed') && report.includes('essentialsdx.command.flyspeed.others'));
  assert.equal(row('DXNoPerm'), undefined);
  await command(actor, '/walkspeed 6 DXNoPerm', text => text.includes('walk speed set to 6 for dxnoperm'));
  await wait(() => Math.abs(guest.abilities.walkingSpeed - .3) < .00001, 'assigned guest speed');
  guest.client.end('permission-checked restore test'); await wait(() => guest.ended, 'guest disconnect'); await delay(2000);
  guest = await login('DXNoPerm'); assert.equal(row('DXNoPerm').walk, 6);
  assert(Math.abs(guest.abilities.walkingSpeed - .1) < .00001, 'Unauthorized saved mode resets native speed on join');
  await command(actor, '/walkspeed reset DXNoPerm', text => text.includes('walk speed set to 2 for dxnoperm'));
  assert.equal(row('DXNoPerm'), undefined);
  actor.client.end('reconnect speed test'); await wait(() => actor.ended, 'actor disconnect'); await delay(2000);
  actor = await login('DXAudit'); speed(actor, 4, 3); assert.deepEqual({...row('DXAudit')}, {walk: 4, fly: 3});
  emit('PASS', {platform, stage, checks: ['independent-walk-flight', 'durable-before-message', 'invalid-level-denied',
    'other-owner-target', 'reset-other', 'flight-not-granted', 'non-op-denied', 'permission-inspector',
    'unauthorized-native-speed-reset', 'reconnect-restore']});
})().catch(failure => { emit('FAIL', {message: failure.message, stack: failure.stack}); process.exitCode = 1; })
  .finally(async () => { clients.forEach(state => { if (!state.ended) state.client.end('speed acceptance complete'); }); await delay(750); log.end(); });
