import {Cbor,arr,at,bin,check,decode,dict,encode,eq,fields,hex,rec,table,uint} from '../protocol/cbor';
import {domain,id,names,sha,verify} from '../protocol/crypto';
import {validate} from '../protocol/schema';
import {Issuer,bytes,now} from '../issuer/issuer';
import {verifyGraph} from './graph';
import {Hardware} from '../issuer/attestation';
interface Candidate{rid:string;kind:'REDEEM'|'REFRESH';coin:string;body:Cbor;request:Cbor;valid:boolean;}
export class Settlement{
 constructor(readonly issuer:Issuer){}
 private get db(){return this.issuer.db;}
 chunk(v:Cbor){const [hash,index,count,data]=fields(v,4),h=hex(hash),i=Number(uint(index)),n=Number(uint(count,true)),b=bin(data,1,32768);
 check(n<=32&&i<n&&(i===n-1||b.length===32768));
 return this.db.tx(()=>{this.db.run('DELETE FROM chunks WHERE created<?',now()-3600);const old=this.db.get('SELECT * FROM chunks WHERE hash=? AND part=?',h,i);
 if(old){check(old.count===n&&bytes(old.body).equals(b),'Conflicting chunk');return rec(bin(hash),BigInt(i));}
 const first=this.db.get('SELECT count FROM chunks WHERE hash=? LIMIT 1',h);check(!first||first.count===n);
 check(this.db.get('SELECT COUNT(*) AS n FROM chunks').n<4096,'Upload capacity');this.db.run('INSERT INTO chunks VALUES(?,?,?,?,?)',h,i,n,b,now());return rec(bin(hash),BigInt(i));});}
 private markSpend(coin:string,rid:string,kind:string,evidence:Buffer):boolean{
  const prev=this.db.get('SELECT spend FROM spends WHERE coin=?',coin);
  if(!prev){this.db.run('INSERT INTO spends VALUES(?,?,?,?)',coin,rid,kind,evidence);return false;}
  if(prev.spend===rid)return false;
  const inserted=this.db.run('INSERT OR IGNORE INTO conflict_spends VALUES(?,?,?,?)',coin,rid,kind,evidence);
  if(!inserted.changes)return false;
  this.db.run('INSERT OR IGNORE INTO quarantine VALUES(?,?)',coin,'double-spend');
  const owner=this.db.get('SELECT wallet FROM coins WHERE id=?',coin);check(owner);
  this.db.run('UPDATE wallets SET revoked=1 WHERE id=?',owner.wallet);
  this.db.run('INSERT INTO outbox(kind,body,created) VALUES(?,?,?)','CONFLICT',JSON.stringify({coin,first:prev.spend,second:rid,wallet:owner.wallet}),now());
  return true;
 }
 private propagate():boolean{
 const res=this.db.run(`WITH RECURSIVE descendants(id) AS (SELECT coin FROM quarantine UNION SELECT links.child FROM links JOIN descendants ON links.parent=descendants.id)
 INSERT OR IGNORE INTO quarantine(coin,reason) SELECT id,'ancestor conflict' FROM descendants`);return Number(res.changes)>0;
 }
 private eligible(coin:string,wallet:string,rid:string):boolean{
  const row=this.db.get('SELECT id,revoked FROM wallets WHERE id=?',wallet);if(!row||row.revoked)return false;
  if(this.db.get('SELECT spend FROM spends WHERE coin=?',coin)?.spend!==rid||
     this.db.get('SELECT 1 FROM conflict_spends WHERE coin=?',coin))return false;
  const ancestors=this.db.all(`WITH RECURSIVE ancestry(id) AS (SELECT ? UNION SELECT links.parent FROM links JOIN ancestry ON links.child=ancestry.id)
 SELECT a.id,c.hardware,q.coin AS quarantined FROM ancestry a LEFT JOIN coins c ON c.id=a.id LEFT JOIN quarantine q ON q.coin=a.id`,coin);
  return ancestors.every(x=>x.hardware&&!x.quarantined&&this.issuer.permitted(JSON.parse(x.hardware) as Hardware));
 }
 private request(v:Cbor,kind:'REDEEM'|'REFRESH',wallet:string):Candidate|undefined{
  try{
   validate(kind==='REDEEM'?'redeem':'refresh',v);const b=at(v,0),rid=id(kind==='REDEEM'?names.redeem:names.refresh,b).toString('hex'),coin=hex(at(b,2));
   let valid=false;
   try{check(bin(at(b,1)).equals(this.issuer.network));const c=this.db.get('SELECT wallet,output FROM coins WHERE id=?',coin);
    check(c&&c.wallet===wallet&&(kind!=='REDEEM'||hex(at(b,3))===wallet));const out=decode(bytes(c.output));
    verify(bin(at(out,1),1,512),domain(kind==='REDEEM'?'OTC/REDEEM/v1':'OTC/REFRESH/v1',Buffer.from(rid,'hex'),bin(at(b,2))),bin(at(v,1),8,72));valid=true;
   }catch{/* no authenticated spend evidence */}
   return {rid,kind,coin,body:b,request:v,valid};
  }catch{return undefined;}
 }
 private refreshTarget(c:Candidate,bundle:Cbor,wallet:string):{out:Cbor;hardware:Hardware;fragment:Cbor}|undefined{
  try{const b=c.body,spki=bin(at(b,3),1,512),proof=at(b,4),binding=at(b,5),pid=id(names.proof,proof).toString('hex');
   check(eq(dict(at(bundle,3)).get(pid)!,proof)&&eq(dict(at(bundle,5)).get(pid)!,binding));
   const old=this.db.get('SELECT amount FROM coins WHERE id=?',c.coin);check(old);
   const out=rec(BigInt(old.amount),spki,Buffer.from(pid,'hex'),Buffer.from(wallet,'hex'));
   const challenge=id('OTC/REFRESH-KEY/v1',this.issuer.network,Buffer.from(c.coin,'hex'),bin(at(b,6)));
   const hardware=this.issuer.output(out,bundle,true,challenge);
   check(!this.db.get('SELECT 1 FROM coins WHERE key_id=?',sha(spki).toString('hex')));
   const held=this.db.all('SELECT c.amount FROM coins c LEFT JOIN spends s ON c.id=s.coin WHERE c.wallet=? AND s.coin IS NULL',wallet).reduce((a,x)=>a+BigInt(x.amount),0n);
   check(held+BigInt(old.amount)<=uint(at(this.issuer.cfg.policy,3)));
   const certs=dict(at(bundle,4)),wallets=dict(at(bundle,6));
   const fragment=rec(table(new Map()),table(new Map()),table(new Map()),table(new Map([[pid,proof]])),
    table(new Map(arr(at(proof,1)).map(x=>[hex(x),certs.get(hex(x))!]))),table(new Map([[pid,binding]])),
    table(new Map([[wallet,wallets.get(wallet)!]])),table(new Map()));
   return {out,hardware,fragment};
  }catch{return undefined;}
 }
 result(v:Cbor){
 const [query,sig,cert]=fields(v,3),[version,network,wid,hash]=fields(query,4);check(uint(version)===1n&&bin(network).equals(this.issuer.network));const wallet=this.issuer.walletCert(cert),h=hex(hash);check(hex(wid)===wallet);
 verify(bin(at(cert,2),1,512),domain('OTC/SETTLEMENT-QUERY/v1',query),bin(sig,8,72));
 return this.db.tx(()=>{
  check(this.issuer.registered(cert,false)===wallet);
  const old=this.db.get('SELECT wallet,result FROM reports WHERE hash=?',h);
  if(old){check(old.wallet===wallet);const previous=decode(bytes(old.result));return this.response(wallet,bin(hash),at(at(previous,0),4));}
  const chunks=this.db.all('SELECT * FROM chunks WHERE hash=? ORDER BY part',h);check(chunks.length>0&&chunks.length===chunks[0].count&&chunks.every((x,i)=>x.part===i&&x.count===chunks.length));
  const raw=Buffer.concat(chunks.map(x=>bytes(x.body)));check(raw.length<=1048576&&sha(raw).equals(bin(hash)));
  const report=decode(raw);validate('report',report);const body=at(report,0);check(bin(at(body,1)).equals(this.issuer.network)&&this.issuer.walletCert(at(body,2))===wallet&&eq(at(body,2),cert));
  verify(bin(at(cert,2),1,512),domain('OTC/SETTLEMENT/v1',sha(encode(body))),bin(at(report,1),8,72));
  const bundle=at(body,3),graph=verifyGraph(this.issuer,bundle);let changed=false;
  for(const n of graph.nodes){
   this.issuer.storeNode(n.id,n.kind,n.value);
   n.outputs.forEach((c,i)=>{check(this.issuer.storeCoin(Buffer.from(n.id,'hex'),i,c.output,c.hardware)===c.id);});
   for(const parent of n.inputs){for(const c of n.outputs)this.db.run('INSERT OR IGNORE INTO links VALUES(?,?)',parent,c.id);
    changed=this.markSpend(parent,n.id,'TX',encode(n.value))||changed;}
  }
  // Repeated output keys are not silently accepted as independent spendable coins.
  const duplicateKeys=this.db.all('SELECT key_id FROM coins GROUP BY key_id HAVING COUNT(*)>1');
  for(const key of duplicateKeys)for(const coin of this.db.all('SELECT id FROM coins WHERE key_id=?',key.key_id)){
   const q=this.db.run('INSERT OR IGNORE INTO quarantine VALUES(?,?)',coin.id,'reused output key');changed=Number(q.changes)>0||changed;
  }
  const candidates:Candidate[]=[];
  for(const kind of ['REDEEM','REFRESH'] as const)for(const req of arr(at(body,kind==='REDEEM'?4:5))){const c=this.request(req,kind,wallet);if(c)candidates.push(c);}
  const unique=new Map<string,Candidate>();
  for(const c of candidates){if(!unique.has(c.rid)||c.valid)unique.set(c.rid,c);if(c.valid)changed=this.markSpend(c.coin,c.rid,c.kind,encode(c.request))||changed;}
  changed=this.propagate()||changed;
  const entries:Cbor[]=[];
  for(const c of unique.values()){
   const prev=c.valid?this.db.get('SELECT * FROM online_results WHERE id=?',c.rid):undefined;
   if(prev){check(prev.wallet===wallet&&prev.kind===c.kind&&prev.coin===c.coin);entries.push(decode(bytes(prev.entry)));continue;}
   let success=c.valid&&this.eligible(c.coin,wallet,c.rid);let mint:Buffer=Buffer.alloc(0);
   if(success&&c.kind==='REFRESH'){
    const target=this.refreshTarget(c,bundle,wallet);
    if(target){const result=this.issuer.createMint(target.out,target.fragment,target.hardware,Buffer.from(c.coin,'hex'));mint=Buffer.from(result.bundle);}
    else success=false;
   }
   const entry=rec(Buffer.from(c.rid,'hex'),c.kind==='REDEEM'?1n:2n,Buffer.from(c.coin,'hex'),success?1n:2n,mint);
   if(c.valid)this.db.run('INSERT INTO online_results VALUES(?,?,?,?,?)',c.rid,c.kind,c.coin,wallet,encode(entry));
   entries.push(entry);
  }
  if(changed)this.issuer.publishTrust();
  const response=this.response(wallet,bin(hash),entries);
  this.db.run('INSERT INTO reports VALUES(?,?,?,?)',h,wallet,raw,encode(response));this.db.run('DELETE FROM chunks WHERE hash=?',h);return response;
 });
 }
 private response(wallet:string,hash:Buffer,entries:Cbor){const body=rec(1n,this.issuer.network,Buffer.from(wallet,'hex'),hash,entries,this.issuer.trust());return this.issuer.signed('OTC/SETTLEMENT-RESULT/v1',body);}
}
