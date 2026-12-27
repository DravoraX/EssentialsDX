// Read-only verification of the JSONL emitted by multi-region.cjs.
// Usage: node analyze-soak.cjs <soak.jsonl> [server.log]
const fs = require('node:fs');
if (!process.argv[2]) throw Error('Supply a soak JSONL path');
const events = fs.readFileSync(process.argv[2], 'utf8').trim().split(/\r?\n/).map(JSON.parse);
const start = events.find(e => e.event === 'START');
const result = events.find(e => e.event === 'RESULT');
if (!start || !result || result.payload.rounds === 0) throw Error('No completed run');
const during = events.filter(e => e.at >= start.at && e.at <= result.at);
const sent = during.filter(e => e.event === 'SENT');
function plain(value) {
  if (typeof value === 'string') return value;
  if (!value || typeof value !== 'object') return '';
  if (Array.isArray(value)) return value.map(plain).join('');
  return String(value.text ?? value[''] ?? '') + plain(value.extra) + plain(value.with);
}
const messages = during.filter(e => e.event === 'MESSAGE').map(e => ({name:e.payload.name, text:plain(e.payload.text)}));
const commands = Object.fromEntries(['/balance','/pay','/heal'].map(c => [c, sent.filter(e => e.payload.command.split(' ')[0] === c).length]));
const replies = {
  balances: messages.filter(m => m.text.includes('ʙᴀʟᴀɴᴄᴇ:') && m.text.includes("'s")).length,
  paid: messages.filter(m => m.text.includes('ᴘᴀɪᴅ ')).length,
  received: messages.filter(m => m.text.includes('ʏᴏᴜ ʀᴇᴄᴇɪᴠᴇᴅ ')).length,
  healed: messages.filter(m => m.text.includes('ʜᴇᴀʟᴇᴅ')).length
};
const errors = during.filter(e => ['ERROR','END','KICK'].includes(e.event));
const unexpected = messages.filter(m => !["'s ʙᴀʟᴀɴᴄᴇ:", 'ᴘᴀɪᴅ ', 'ʏᴏᴜ ʀᴇᴄᴇɪᴠᴇᴅ ', 'ʜᴇᴀʟᴇᴅ'].some(x => m.text.includes(x)));
let regionWorkers = [];
if (process.argv[3]) {
  const server = fs.readFileSync(process.argv[3], 'utf8');
  regionWorkers = [...new Set(server.split(/\r?\n/).filter(l => /DXRegion[0-3] issued server command/.test(l))
    .map(l => l.match(/Folia Region Scheduler Thread #(\d+)/)?.[1]).filter(Boolean))];
}
const passed = errors.length === 0 && unexpected.length === 0 && result.payload.players.every(p => p.ready)
  && commands['/balance'] === replies.balances && commands['/pay'] === replies.paid
  && commands['/pay'] === replies.received && commands['/heal'] === replies.healed;
console.log(JSON.stringify({passed, elapsedMs:result.at-start.at, ...result.payload,
  commands,replies,errors,unexpected,observedRegionWorkers:regionWorkers}, null, 2));
if (!passed) process.exitCode = 1;
