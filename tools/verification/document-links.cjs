const fs=require('node:fs'),path=require('node:path'),assert=require('node:assert/strict');
const root=path.resolve(__dirname,'../..');
const walk=dir=>fs.readdirSync(dir,{withFileTypes:true}).flatMap(e=>e.isDirectory()?walk(path.join(dir,e.name)):[path.join(dir,e.name)]);
// Current canonical guides and release readmes. Copied historical guide snapshots
// are immutable evidence, not canonical docs; inspect those explicitly if desired.
const dist=path.join(root,'dist');
const releases=(fs.existsSync(dist)?walk(dist):[]).filter(f=>process.argv.includes('--include-archives')||path.basename(f)==='README.md');
const files=[path.join(root,'README.md'),path.join(root,'CHANGELOG.md'),...walk(path.join(root,'docs')),...releases].filter(f=>f.endsWith('.md'));
let checked=0;const missing=[];
for(const file of files){const text=fs.readFileSync(file,'utf8').replace(/^```[^\n]*\n[\s\S]*?^```\s*$/gm,'');
 for(const match of text.matchAll(/\]\(([^)]+)\)/g)){let link=match[1].replace(/^<|>$/g,'').split(/\s+"/)[0];if(/^(?:[a-z][\w+.-]*:|#)/i.test(link))continue;link=decodeURIComponent(link.split('#')[0]);if(!link)continue;checked++;const target=path.resolve(path.dirname(file),link);if(!fs.existsSync(target))missing.push({file:path.relative(root,file),link});}}
assert.deepEqual(missing,[],'Broken local document links');console.log(JSON.stringify({files:files.length,checked,missing}));
