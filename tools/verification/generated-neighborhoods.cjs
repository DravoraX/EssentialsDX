// Read-only inspection of disposable Spigot region data. Header presence is NOT FULL generation.
const fs=require('node:fs'),path=require('node:path'),zlib=require('node:zlib');
const deps=process.env.EDX_CLIENT_DEPENDENCIES;if(!deps)throw Error('Set EDX_CLIENT_DEPENDENCIES');
const nbt=require(path.join(deps,'prismarine-nbt'));
const root='C:/Users/ZenBook/.codex/tmp/edx-native-20260915/spigot';
const radius=Number(process.argv[2]||4);if(![3,4].includes(radius))throw Error('Use radius 3|4');
for(const relative of ['world/region','world_nether/DIM-1/region','world_the_end/DIM1/region']){
 const full=new Map(),counts={},directory=path.join(root,relative);
 for(const name of fs.readdirSync(directory).filter(n=>/^r\.-?\d+\.-?\d+\.mca$/.test(n))){
  const match=name.match(/^r\.(-?\d+)\.(-?\d+)\.mca$/),rx=Number(match[1]),rz=Number(match[2]);
  const fd=fs.openSync(path.join(directory,name),'r'),header=Buffer.alloc(4096);
  try{fs.readSync(fd,header,0,4096,0);
   for(let i=0;i<1024;i++){const sector=header.readUIntBE(i*4,3);if(!sector)continue;
    const prefix=Buffer.alloc(5);fs.readSync(fd,prefix,0,5,sector*4096);const size=prefix.readUInt32BE(0),kind=prefix[4];
    if(size<2||size>16*1024*1024||![1,2,3].includes(kind))throw Error('Unsupported native region encoding');
    const compressed=Buffer.alloc(size-1);fs.readSync(fd,compressed,0,size-1,sector*4096+5);
    const bytes=kind===1?zlib.gunzipSync(compressed):kind===2?zlib.inflateSync(compressed):compressed;
    const chunk=nbt.simplify(nbt.parseUncompressed(bytes)),status=chunk.Status;counts[status]=(counts[status]||0)+1;
    if(status==='minecraft:full')full.set((rx*32+i%32)+','+(rz*32+Math.floor(i/32)),chunk.sections?.some(s=>s.block_states?.palette?.some(p=>!['minecraft:air','minecraft:cave_air','minecraft:void_air'].includes(p.Name))));
   }
  }finally{fs.closeSync(fd);}
 }
 const centers=[];for(const [key,solid]of full){if(!solid)continue;const [x,z]=key.split(',').map(Number);let good=true;
  for(let dx=-radius;dx<=radius&&good;dx++)for(let dz=-radius;dz<=radius;dz++)if(!full.has((x+dx)+','+(z+dz)))good=false;
  if(good)centers.push({chunkX:x,chunkZ:z,x:x*16+8,z:z*16+8});
 }
 console.log(JSON.stringify({dimension:relative,counts,full:full.size,radius,centers:centers.slice(0,12)}));
}
