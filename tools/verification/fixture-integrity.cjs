// Read-only, post-stop checks of fixed disposable local fixtures. Never production.
const fs = require('node:fs');
const path = require('node:path');
const net = require('node:net');
const crypto = require('node:crypto');
const assert = require('node:assert/strict');
const {DatabaseSync} = require('node:sqlite');
const root = 'C:/Users/ZenBook/.codex/tmp/edx-native-20260915';
const fixtures = {paper:25579, folia:25580, spigot:25583, purpur:25584};
const expectedHash = process.argv[2];
assert.match(expectedHash || '', /^[a-f0-9]{64}$/, 'Supply the candidate SHA-256');
const version = process.argv[3] || '0.2.11';
assert.match(version, /^0\.2\.\d{1,3}$/, 'Supply a disposable checkpoint version');
async function stopped(port) {
  await new Promise((resolve, reject) => {
    const socket = net.connect({host:'127.0.0.1', port});
    socket.setTimeout(3000);
    socket.once('connect', () => {socket.destroy(); reject(Error(`Stop fixture on ${port} first`));});
    socket.once('timeout', () => {socket.destroy(); reject(Error(`Unable to verify stopped port ${port}`));});
    socket.once('error', error => error.code === 'ECONNREFUSED' ? resolve() : reject(error));
  });
}
function databases(folder) {
  return fs.readdirSync(folder, {withFileTypes:true}).flatMap(entry => {
    const full = path.join(folder, entry.name);
    return entry.isDirectory() ? databases(full) : entry.isFile() && entry.name.endsWith('.sqlite') ? [full] : [];
  });
}
(async () => {
  for (const port of [...Object.values(fixtures), 55439]) await stopped(port);
  const results = [];
  for (const [platform] of Object.entries(fixtures)) {
    const plugins = path.join(root, platform, 'plugins');
    assert.equal(fs.readdirSync(plugins).filter(name => /NativeSaleCheckpointGate|SpigotRtpAcceptanceFixture|NativeStoragePermissionFixture|NativePermissionFixture|NativeRecoveryMatrixFixture|NativeLookupFixture|NativeTravelMenuFixture/i.test(name) && name.endsWith('.jar')).length, 0,
      'Remove test helper JARs recoverably first');
    const remapped = path.join(plugins, '.paper-remapped');
    if (fs.existsSync(remapped)) assert.equal(fs.readdirSync(remapped)
      .filter(name => /NativeSaleCheckpointGate|SpigotRtpAcceptanceFixture|NativeStoragePermissionFixture|NativePermissionFixture|NativeRecoveryMatrixFixture|NativeLookupFixture|NativeTravelMenuFixture/i.test(name) && name.endsWith('.jar')).length, 0,
      'Remove remapped test helper JARs recoverably first');
    const candidate = path.join(plugins, `EssentialsDX-${version}.jar`);
    assert.equal(crypto.createHash('sha256').update(fs.readFileSync(candidate)).digest('hex'), expectedHash);
    const data = path.join(plugins, 'EssentialsDX');
    const files = databases(data);
    assert.equal(files.length, 6, `${platform}: unexpected fixture database count; review new storage explicitly`);
    for (const file of files) {
      const db = new DatabaseSync(file, {readOnly:true});
      try {
        assert.deepEqual(db.prepare('PRAGMA integrity_check').all().map(row => row.integrity_check), ['ok']);
        assert.deepEqual(db.prepare('PRAGMA foreign_key_check').all(), []);
        assert.equal(db.prepare("SELECT COUNT(*) n FROM sqlite_master WHERE type='trigger' AND name='edx_disposable_sale_boundary'").get().n, 0,
          'Temporary failure trigger remains; review checkpoint before restarting');
      } finally {db.close();}
      results.push({platform, database:path.relative(data, file), integrity:'ok', foreignKeys:'ok'});
    }
  }
  console.log(JSON.stringify({event:'PASS', candidateSha256:expectedHash, stoppedFixtures:4,
    postgresStopped:true, checkedDatabases:results.length, results}));
})().catch(error => {console.error(error); process.exitCode = 1;});
