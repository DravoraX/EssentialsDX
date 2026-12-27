// Read-only verification of existing disposable RTP/admin packet logs.
const fs=require('node:fs'),path=require('node:path'),assert=require('node:assert/strict');
const file=path.resolve(process.argv[2]||'');
const root=path.resolve(__dirname,'../acceptance');
if(path.dirname(file)!==root||!/^rtp-admin-255(79|80)-\d+\.jsonl$/.test(path.basename(file)))throw Error('Use a disposable Paper/Folia RTP log');
const events=fs.readFileSync(file,'utf8').trim().split(/\r?\n/).map(l=>JSON.parse(l));
const plain=x=>typeof x==='string'?x:Array.isArray(x)?x.map(plain).join(''):x&&typeof x==='object'?(x.text||x['']||'')+plain(x.extra||[]):'';
for(const world of ['overworld','nether','end']){
 const begin=events.findIndex(e=>e.event==='COMMAND'&&e.payload==='/rtp '+world);
 const end=events.findIndex((e,i)=>i>begin&&e.event==='RTP_PASS'&&e.payload.world===world);assert(begin>=0&&end>begin,'Successful world '+world);
 const segment=events.slice(begin,end+1),titles=segment.filter(e=>e.event==='TITLE');
 assert.deepEqual(titles.map(e=>plain(e.payload).match(/([1-5])$/)?.[1]),['5','4','3','2','1']);
 const position=segment.find(e=>e.event==='POSITION');assert(position.at-titles[0].at>=4500,'Five-second warmup before movement');
 console.log(JSON.stringify({event:'COUNTDOWN_VERIFIED',world,titles:5,millisecondsBeforeMovement:position.at-titles[0].at}));
}
