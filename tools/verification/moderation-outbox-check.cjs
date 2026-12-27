// Read-only post-stop verification for disposable native fixtures. Never a live server.
const fs = require('node:fs'), path = require('node:path'), net = require('node:net');
const { DatabaseSync } = require('node:sqlite'), { createHash } = require('node:crypto');
const assert = require('node:assert/strict');
const platform = process.argv[2];
if (!['paper', 'folia'].includes(platform)) throw Error('Choose paper or folia disposable fixture.');
const base = 'C:/Users/ZenBook/.codex/tmp/edx-native-20260915';
const server = path.join(base, platform), root = path.join(server, 'plugins/EssentialsDX');
async function stopped() {
  await new Promise((resolve, reject) => {
    const socket = net.connect({ host: '127.0.0.1', port: platform === 'folia' ? 25580 : 25579 });
    socket.setTimeout(3000);
    socket.once('connect', () => { socket.destroy(); reject(Error('Stop the disposable server first.')); });
    socket.once('timeout', () => { socket.destroy(); reject(Error('Cannot verify that the server is stopped.')); });
    socket.once('error', error => error.code === 'ECONNREFUSED' ? resolve() : reject(error));
  });
}
(async () => {
  await stopped();
  const configuration = fs.readFileSync(path.join(root, 'modules/discord/config.yml'), 'utf8');
  assert.match(configuration, /^enabled: false\s*$/m, 'No native Discord integration is authorized for this fixture.');
  const db = new DatabaseSync(path.join(root, 'data/moderation.yml.sqlite'), { readOnly: true });
  let stats, audits, cases;
  try {
    assert.equal(db.prepare('PRAGMA integrity_check').get().integrity_check, 'ok');
    assert.equal(db.prepare('SELECT COUNT(*) n FROM edx_discord_outbox').get().n, 0, 'Disabled events must not queue historical notices.');
    stats = db.prepare('SELECT delivered,discarded,retried FROM edx_discord_stats WHERE id=1').get();
    assert.deepEqual({ ...stats }, { delivered: 0, discarded: 0, retried: 0 });
    audits = db.prepare('SELECT COUNT(*) n FROM edx_punishment_audit').get().n;
    cases = db.prepare('SELECT COUNT(*) n FROM edx_case_events').get().n;
    assert.ok(audits > 0 && cases > 0, 'Existing moderation audit must remain intact.');
  } finally { db.close(); }
  const log = fs.readFileSync(path.join(server, 'logs/latest.log'), 'utf8');
  assert.match(log, /Moderation Discord: queued=0, delivered=0, discarded=0, retries=0, blocked=0/);
  assert.match(log, /Stopping server/);
  const jars = fs.readdirSync(path.join(server, 'plugins'), { withFileTypes: true })
    .filter(entry => entry.isFile() && /^EssentialsDX-[0-9][A-Za-z0-9.-]*\.jar$/.test(entry.name));
  assert.equal(jars.length, 1, 'Fixture must contain exactly one versioned EssentialsDX JAR.');
  const jar = createHash('sha256').update(fs.readFileSync(path.join(server, 'plugins', jars[0].name))).digest('hex');
  console.log(JSON.stringify({ event: 'PASS', platform, jar, integrity: 'ok', pendingNotices: 0,
    counters: stats, punishmentAuditRows: audits, caseAuditRows: cases,
    checks: ['native-schema-upgrade', 'disabled-event-privacy', 'cached-diagnostics', 'post-stop-sqlite-integrity'] }));
})().catch(error => { console.error(error.message); process.exitCode = 1; });
