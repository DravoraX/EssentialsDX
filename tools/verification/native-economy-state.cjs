// Read-only post-stop checks of the two disposable economy accounts; never production.
const fs=require('node:fs'),path=require('node:path'),net=require('node:net'),assert=require('node:assert/strict');
const {DatabaseSync}=require('node:sqlite');
const platform=process.argv[2],ports={paper:25579,folia:25580,purpur:25584,spigot:25583};
if(!ports[platform])throw Error('Choose disposable paper, folia, purpur or spigot');
const deps=process.env.EDX_CLIENT_DEPENDENCIES;if(!deps)throw Error('Set EDX_CLIENT_DEPENDENCIES');
const nbt=require(path.join(deps,'prismarine-nbt'));
const root=path.join('C:/Users/ZenBook/.codex/tmp/edx-native-20260915',platform);
(async()=>{
  await new Promise((resolve,reject)=>{
    const socket=net.connect({host:'127.0.0.1',port:ports[platform]});socket.setTimeout(3000);
    socket.once('connect',()=>{socket.destroy();reject(Error('Stop fixture first'));});
    socket.once('timeout',()=>{socket.destroy();reject(Error('Unable to verify stopped fixture'));});
    socket.once('error',e=>e.code==='ECONNREFUSED'?resolve():reject(e));
  });
  const database=platform==='paper'?'economy.yml.sqlite':'economy.sqlite';
  const db=new DatabaseSync(path.join(root,'plugins/EssentialsDX/data',database),{readOnly:true});
  let accounts,sales,verifiedCredits=0;
  try{
    assert.equal(db.prepare('PRAGMA integrity_check').get().integrity_check,'ok');
    accounts=db.prepare('SELECT name,balance FROM edx_accounts WHERE name IN (?,?) ORDER BY name').all('DXRegion2','DXRegion3');
    assert.equal(accounts.length,2);for(const account of accounts)assert.equal(Number(account.balance),1000);
    assert.equal(db.prepare("SELECT COUNT(*) n FROM edx_sales WHERE state NOT IN ('COMPLETE','CANCELLED')").get().n,0);
    sales=db.prepare('SELECT state,COUNT(*) records FROM edx_sales GROUP BY state').all();
    const units=value=>{
      assert.match(value,/^\d+(\.\d{1,8})?$/,'Unexpected exact-decimal payload');
      const [whole,fraction='']=value.split('.');
      return BigInt(whole)*100000000n+BigInt(fraction.padEnd(8,'0'));
    };
    const completed=db.prepare("SELECT s.id,s.player_id,s.amount,t.action,t.source_id,t.target_id,t.amount credit,t.successful "
      +"FROM edx_sales s LEFT JOIN edx_transactions t ON t.id=s.id WHERE s.state='COMPLETE'").all();
    for(const sale of completed){
      assert.equal(sale.action,'DEPOSIT','Completed sale missing its deposit record');
      assert.equal(sale.successful,1);assert.equal(sale.source_id,sale.player_id);assert.equal(sale.target_id,sale.player_id);
      assert.equal(units(sale.credit),units(sale.amount),'Completed sale credit differs from its durable quote');verifiedCredits++;
    }
  }finally{db.close();}
  const raw=fs.readFileSync(path.join(root,'world/playerdata/350f43d8-fbab-30ea-bc53-56ce4e1a1338.dat'));
  const player=nbt.simplify((await nbt.parse(raw)).parsed);assert.deepEqual(player.Inventory,[]);
  console.log(JSON.stringify({event:'PASS',platform,integrity:'ok',accounts,sales,verifiedCredits,pendingSales:0,persistedSellerInventory:[]}));
})().catch(e=>{console.error(e);process.exitCode=1;});
