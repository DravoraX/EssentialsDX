// Existing OP account on fixed disposable localhost fixtures only; never grants OP.
const path = require('node:path');
const [platform, action] = process.argv.slice(2);
const ports = {paper: 25579, folia: 25580, purpur: 25584, spigot: 25583};
if (!ports[platform] || action !== 'stop') throw Error('Use paper|folia|purpur|spigot stop');
const deps = process.env.EDX_CLIENT_DEPENDENCIES;
if (!deps) throw Error('Set EDX_CLIENT_DEPENDENCIES');
const mc = require(path.join(deps, 'minecraft-protocol'));
const nbt = require(path.join(deps, 'prismarine-nbt'));
const client = mc.createClient({host: '127.0.0.1', port: ports[platform], username: 'DXAudit',
  auth: 'offline', version: '1.21.11', clientSettings: {viewDistance: 2}});
let loading = true, started = false, sentStop = false;
const watchdog = setTimeout(() => { console.error('Fixture admin timed out'); process.exitCode = 1; client.end(); }, 60000);
client.on('respawn', () => loading = true);
client.on('position', packet => {
  client.write('teleport_confirm', {teleportId: packet.teleportId});
  if (loading) { client.write('player_loaded', {}); loading = false; }
  if (started) return;
  started = true;
  setTimeout(() => client.chat('/essentialsdx doctor'), 2000);
  setTimeout(() => client.chat('/essentialsdx debug'), 5000);
  setTimeout(() => { sentStop = true; client.chat('/minecraft:stop'); }, 8000);
});
client.on('chunk_batch_finished', () => client.write('chunk_batch_received', {chunksPerTick: 8}));
client.on('system_chat', packet => {
  let content; try { content = nbt.simplify(packet.content); } catch { content = packet.content; }
  console.log(JSON.stringify({event: 'CHAT', content}));
});
client.on('error', error => { console.error(error.message); process.exitCode = 1; });
client.on('end', reason => {
  clearTimeout(watchdog);
  if (!sentStop) process.exitCode = 1;
  console.log(JSON.stringify({event: 'END', reason, sentStop}));
});
