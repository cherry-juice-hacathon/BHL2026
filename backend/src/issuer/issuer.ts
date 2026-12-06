import {Cbor,arr,at,bin,check,decode,dict,encode,eq,fields,hex,rec,str,table,uint} from '../protocol/cbor';
import {coinId,domain,id,names,nonce,pub,sha,sign,verify,walletId} from '../protocol/crypto';
import {validate} from '../protocol/schema';
import {Config} from './config';
import {LedgerDb} from './db';
import {attest,Hardware,ModelRule,IssuerAttestationError,UsageMode} from './attestation';
export const bytes=(x:Uint8Array)=>Buffer.from(x);
export const now=()=>Math.floor(Date.now()/1000);
export class ExpiredMintChallenge extends Error {}
export type ModelVariant=ModelRule & {usageLimit:UsageMode;archived:boolean;revoked:boolean};
export class Issuer{
 constructor(readonly cfg:Config,readonly db:LedgerDb){db.tx(()=>{if(!db.get('SELECT version FROM trust LIMIT 1')||!db.get("SELECT v FROM meta WHERE k='variant_policy_v1'")){this.publishTrust();db.run("INSERT OR REPLACE INTO meta(k,v) VALUES('variant_policy_v1','1')");}});}
 get network(){return this.cfg.network;}
 models():ModelRule[]{const rules=new Map(this.cfg.attestation.models.map(m=>[JSON.stringify([m.brand,m.model,m.profile]),m]));for(const row of this.db.all('SELECT * FROM managed_models')){const key=JSON.stringify([row.brand,row.model,row.profile]);const base=rules.get(key);rules.set(key,{brand:row.brand,model:row.model,profile:row.profile,qualified:!!row.qualified||!!base?.qualified,newKeys:!!row.new_keys&&!row.archived});}return [...rules.values()];}
 modelVariants():ModelVariant[]{
  const rules=new Map<string,ModelVariant>(),key=(m:Pick<ModelRule,'brand'|'model'|'profile'|'usageLimit'>)=>JSON.stringify([m.brand,m.model,m.profile,m.usageLimit]);
  const groupRevoked=(m:Pick<ModelRule,'brand'|'model'|'profile'>)=>!!this.db.get('SELECT 1 FROM revoked_models WHERE brand=? AND model=? AND profile=?',m.brand,m.model,m.profile);
  for(const m of this.models())for(const usageLimit of ['hardware','software'] as const){
   const variant={...m,usageLimit,archived:this.modelArchived(m),revoked:groupRevoked(m),newKeys:this.newKeys(m)};
   rules.set(key(variant),variant);
  }
  for(const row of this.db.all('SELECT * FROM model_variants')){
   const variant:ModelVariant={brand:row.brand,model:row.model,profile:row.profile,usageLimit:row.usage,qualified:!!row.qualified,archived:!!row.archived,revoked:!!row.revoked||groupRevoked(row),newKeys:!!row.new_keys&&!row.archived&&!row.revoked&&!groupRevoked(row)};
   rules.set(key(variant),variant);
  }
  return [...rules.values()];
 }
 modelArchived(m:Pick<ModelRule,'brand'|'model'|'profile'>){return !!this.db.get('SELECT 1 FROM managed_models WHERE brand=? AND model=? AND profile=? AND archived=1',m.brand,m.model,m.profile);}
 walletBudget(wallet:string){const cap=this.issuanceBudget(),v=this.db.get('SELECT budget FROM wallet_limits WHERE wallet=?',wallet)?.budget;return v===undefined||BigInt(v)>cap?cap:BigInt(v);}
 newKeys(m:{brand:string;model:string;profile:number;newKeys:boolean}){return !this.modelArchived(m)&&!this.db.get('SELECT 1 FROM disabled_models WHERE brand=? AND model=? AND profile=?',m.brand,m.model,m.profile)&&!this.db.get('SELECT 1 FROM revoked_models WHERE brand=? AND model=? AND profile=?',m.brand,m.model,m.profile)&&(m.newKeys||!!this.db.get('SELECT 1 FROM enabled_models WHERE brand=? AND model=? AND profile=?',m.brand,m.model,m.profile));}
 issuancePaused(){return this.db.get("SELECT v FROM admin_settings WHERE k='issuance_paused'")?.v==='1';}
 issuanceBudget(){const v=this.db.get("SELECT v FROM admin_settings WHERE k='issuance_budget'")?.v;return v===undefined||BigInt(v)>this.cfg.issueBudget?this.cfg.issueBudget:BigInt(v);}
 signed(name:string,body:Cbor){return rec(body,sign(this.cfg.key,domain(name,body)));}
 walletCert(cert:Cbor):string{
 validate('wallet',cert);check(bin(at(cert,1)).equals(this.network));const spki=bin(at(cert,2),1,512);
 verify(this.cfg.spki,domain('OTC/WALLET-CERT/v1',rec(...fields(cert,6).slice(0,5))),bin(at(cert,5),8,72));return walletId(spki).toString('hex');
 }
 registered(cert:Cbor,active=true){const w=this.walletCert(cert),row=this.db.get('SELECT * FROM wallets WHERE id=?',w);check(row&&bytes(row.cert).equals(encode(cert))&&(!active||!row.revoked),'Wallet not active');return w;}
 trust(){return bytes(this.db.get('SELECT package FROM trust ORDER BY version DESC LIMIT 1').package);}
 policy(){const p=this.cfg.policy,h=id(names.policy,p),k=h.toString('hex');const old=this.db.get('SELECT body FROM policies WHERE id=?',k);if(old)return decode(bytes(old.body));const signed=rec(p,sign(this.cfg.key,domain('OTC/POLICY-SIGN/v1',h)));this.db.run('INSERT INTO policies VALUES(?,?)',k,encode(signed));return signed;}
 /** Demo only: keep trust version monotonic so old clients cannot roll back their trust cache. */
 resetDemo(){
  check(this.cfg.allowDemoReset===true,'Demo reset disabled');
  const tables=['wallets','registration','mint_requests','nodes','coins','issuer_keys','spends','conflict_spends','links','quarantine','online_results','policies','trust','managed_models','model_variants','admin_notes','wallet_limits','enabled_models','admin_settings','disabled_models','revoked_models','revoked_serials','outbox','chunks','reports','issuance'] as const;
  this.db.sql.exec('PRAGMA secure_delete=ON');
  const version=this.db.tx(()=>{
   const actual=this.db.all("SELECT name FROM sqlite_schema WHERE type='table' AND name NOT LIKE 'sqlite_%' AND name<>'meta'").map(x=>x.name).sort();
   check(JSON.stringify(actual)===JSON.stringify([...tables].sort()),'Reset table manifest mismatch');
   const previous=this.db.get('SELECT MAX(version) AS v FROM trust').v??0;
   for(const table of tables)this.db.run('DELETE FROM '+table);
   this.db.run("DELETE FROM sqlite_sequence WHERE name='outbox'");
   this.publishTrust(previous+1);
   return previous+1;
  });
  // The committed reset remains successful even if a checkpoint cannot truncate the WAL.
  let walTruncated=false;try{walTruncated=Number(this.db.get('PRAGMA wal_checkpoint(TRUNCATE)').busy)===0;}catch{/* storage cleanup is best effort */}
  return {ok:true,trustVersion:version,walTruncated};
 }
 publishTrust(nextVersion?:number){
 const version=nextVersion??((this.db.get('SELECT MAX(version) AS v FROM trust').v??0)+1);
 const sorted=(a:Cbor[])=>a.sort((x,y)=>Buffer.compare(encode(x),encode(y)));
 const variants=this.modelVariants();
 const usage=(mode:UsageMode)=>mode==='hardware'?1n:2n;
 const rules=sorted(variants.filter(m=>m.qualified||this.cfg.attestation.allowExperimental).map(m=>rec(m.brand,m.model,[BigInt(m.profile)],m.newKeys?1n:0n,usage(m.usageLimit),m.qualified?1n:0n)));
 const body=rec(BigInt(version),this.network,BigInt(now()),[this.cfg.spki],sorted(this.cfg.attestation.roots),this.policy(),rules,
 sorted(this.db.all('SELECT serial FROM revoked_serials').map(x=>Buffer.from(x.serial,'hex'))),
 sorted([...this.db.all('SELECT * FROM revoked_models').map(x=>rec(x.brand,x.model,BigInt(x.profile))),...variants.filter(m=>m.revoked).map(m=>rec(m.brand,m.model,BigInt(m.profile),usage(m.usageLimit)))]),
 sorted(this.db.all('SELECT id FROM wallets WHERE revoked=1').map(x=>Buffer.from(x.id,'hex'))),
 sorted(this.db.all('SELECT coin FROM quarantine').map(x=>Buffer.from(x.coin,'hex'))));
 validate('trustBody',body);const raw=encode(rec(body,sign(this.cfg.key,domain('OTC/TRUST-SIGN/v1',id(names.trust,body)))),Number(uint(at(this.cfg.policy,8))));
 this.db.run('INSERT INTO trust VALUES(?,?)',version,raw);this.db.run('INSERT INTO outbox(kind,body,created) VALUES(?,?,?)','TRUST',JSON.stringify({version}),now());return raw;
 }
 registrationChallenge(v:Cbor){const [network,spki,name]=fields(v,3);check(bin(network).equals(this.network));const p=bin(spki,1,512);pub(p);const n=str(name,128);
 return this.db.tx(()=>{this.db.run('DELETE FROM registration WHERE expires<?',now());check(this.db.get('SELECT COUNT(*) AS n FROM registration').n<10000,'Challenge capacity');const c=nonce();this.db.run('INSERT INTO registration(challenge,spki,name,expires) VALUES(?,?,?,?)',c.toString('hex'),p,n,now()+300);return rec(c);});}
 register(v:Cbor){
 if(v instanceof Map&&v.size===5)throw new IssuerAttestationError('ATTESTATION_REQUIRED');
 const [request,sig]=fields(v,2),[network,spki,name,challenge,evidence]=fields(request,5);check(bin(network).equals(this.network));const p=bin(spki,1,512),n=str(name,128),c=bin(challenge),wid=walletId(p).toString('hex');
 verify(p,domain('OTC/REGISTER-ATTESTED/v1',request),bin(sig,8,72));
 return this.db.tx(()=>{const ch=this.db.get('SELECT * FROM registration WHERE challenge=?',c.toString('hex'));check(ch&&bytes(ch.spki).equals(p)&&ch.name===n&&ch.expires>=now(),'Invalid challenge');const [key,chain]=fields(evidence,2);
 const certs=arr(chain,2,32).map(x=>bin(x,1,32768)),hashes=certs.map(sha);
 const proof=rec(bin(key,1,512),hashes,c);
 this.freshAttestation(proof,new Map(hashes.map((h,i)=>[h.toString('hex'),certs[i]])),c);
 const old=this.db.get('SELECT * FROM wallets WHERE id=?',wid);
 if(old){check(!old.revoked&&old.name===n&&bytes(old.spki).equals(p));return rec(decode(bytes(old.cert)),this.trust());}
 check(!ch.used);const body=rec(1n,this.network,p,1n,n);const cert=rec(...fields(body,5),sign(this.cfg.key,domain('OTC/WALLET-CERT/v1',body)));this.db.run('INSERT INTO wallets(id,spki,cert,name) VALUES(?,?,?,?)',wid,p,encode(cert),n);this.db.run('UPDATE registration SET used=1 WHERE challenge=?',c.toString('hex'));return rec(cert,this.trust());});}
 mintChallenge(v:Cbor){const [body,sig,cert]=fields(v,3),[net,wallet,request,amount]=fields(body,4);check(bin(net).equals(this.network));const a=uint(amount,true);check(a<=uint(at(this.cfg.policy,1)));const rid=hex(request);
 verify(bin(at(cert,2),1,512),domain('OTC/MINT-CHALLENGE/v1',body),bin(sig,8,72));
 return this.db.tx(()=>{const w=this.registered(cert);check(hex(wallet)===w);const old=this.db.get('SELECT * FROM mint_requests WHERE wallet=? AND request=?',w,rid);if(old){check(old.amount===a.toString()&&(old.result||old.expires>=now()));return rec(bin(request),bytes(old.challenge));}
 check(this.db.get('SELECT COUNT(*) AS n FROM mint_requests WHERE wallet=? AND result IS NULL AND expires>=?',w,now()).n<32);const c=nonce();this.db.run('INSERT INTO mint_requests(wallet,request,amount,challenge,expires) VALUES(?,?,?,?,?)',w,rid,a.toString(),c,now()+300);return rec(bin(request),c);});}
 /** Shared current-policy gate for registration, ISSUE and REFRESH. */
 freshAttestation(proof:Cbor,certs:Map<string,Cbor>,challenge:Buffer):Hardware{
  try {
   check(arr(at(proof,1)).length<=Number(uint(at(this.cfg.policy,6))));
   const models=this.modelVariants();
   const h=attest(proof,certs,challenge,{...this.cfg.attestation,models},true);
   if(h.serials.some(s=>this.db.get('SELECT 1 FROM revoked_serials WHERE serial=?',s)))throw new IssuerAttestationError('CERTIFICATE_REVOKED');
   return h;
  }catch(e){if(e instanceof IssuerAttestationError)throw e;throw new IssuerAttestationError('ATTESTATION_INVALID');}
 }
 output(out:Cbor,bundle:Cbor,fresh:boolean,challenge?:Buffer):Hardware{
 validate('output',out);const pid=hex(at(out,2)),wid=hex(at(out,3)),spki=bin(at(out,1),1,512);
 const proof=dict(at(bundle,3)).get(pid)!;validate('proof',proof);check(id(names.proof,proof).toString('hex')===pid&&bin(at(proof,0),1,512).equals(spki));const binding=dict(at(bundle,5)).get(pid)!;validate('binding',binding);const b=at(binding,0);
 const cert=dict(at(bundle,6)).get(wid)!;check(this.walletCert(cert)===wid);
 check(bin(at(b,1)).equals(this.network)&&bin(at(b,2),1,512).equals(spki)&&hex(at(b,3))===pid&&hex(at(b,4))===wid&&eq(at(b,5),at(proof,2)));
 verify(bin(at(cert,2),1,512),domain('OTC/BIND/v1',b),bin(at(binding,1),8,72));
 const expected=challenge??bin(at(proof,2));
 return fresh?this.freshAttestation(proof,dict(at(bundle,4)),expected):attest(proof,dict(at(bundle,4)),expected,{...this.cfg.attestation,models:this.modelVariants()},false);
 }
 permitted(h:Hardware){return !this.db.get('SELECT 1 FROM revoked_models WHERE brand=? AND model=? AND profile=?',h.brand,h.model,h.profile)&&!this.db.get('SELECT 1 FROM model_variants WHERE brand=? AND model=? AND profile=? AND revoked=1 AND (usage=? OR ? IS NULL)',h.brand,h.model,h.profile,h.usageLimit??null,h.usageLimit??null)&&!h.serials.some(s=>this.db.get('SELECT 1 FROM revoked_serials WHERE serial=?',s));}
 storeCoin(origin:Buffer,index:number,out:Cbor,h:Hardware){const cid=coinId(origin,index).toString('hex'),raw=encode(out),key=sha(bin(at(out,1),1,512)).toString('hex');const old=this.db.get('SELECT * FROM coins WHERE id=?',cid);
 if(old){check(bytes(old.output).equals(raw));return cid;}this.db.run('INSERT INTO coins VALUES(?,?,?,?,?,?,?)',cid,origin.toString('hex'),hex(at(out,3)),key,uint(at(out,0)).toString(),raw,JSON.stringify(h));return cid;}
 storeNode(nid:string,kind:string,node:Cbor){const raw=encode(node),old=this.db.get('SELECT * FROM nodes WHERE id=?',nid);if(old){check(old.kind===kind&&eq(at(decode(bytes(old.body)),0),at(node,0)));return;}this.db.run('INSERT INTO nodes VALUES(?,?,?)',nid,kind,raw);}
 createMint(out:Cbor,fragment:Cbor,h:Hardware,old?:Buffer){const signed=this.policy(),pol=id(names.policy,at(signed,0)),body=rec(1n,this.network,'OTC-TEST',sha(this.cfg.spki),nonce(),old?2n:1n,old??Buffer.alloc(32),pol,[out]);const mid=id(names.mint,body),mint=rec(body,sign(this.cfg.key,domain('OTC/MINT-SIGN/v1',mid)));const key=sha(bin(at(out,1),1,512)).toString('hex');
 check(!this.db.get('SELECT 1 FROM coins WHERE key_id=?',key),'Reused issuance key');this.db.run('INSERT INTO issuer_keys VALUES(?,?)',key,mid.toString('hex'));this.storeNode(mid.toString('hex'),'MINT',mint);const cid=this.storeCoin(mid,0,out,h);
 if(old)this.db.run('INSERT OR IGNORE INTO links VALUES(?,?)',old.toString('hex'),cid);
 const maps=fields(fragment,8).map(dict),pid=hex(at(out,2)),wid=hex(at(out,3));
 const proof=maps[3].get(pid)!;const chain=arr(at(proof,1)).map(x=>[hex(x),maps[4].get(hex(x))!] as [string,Cbor]);
 const result=rec(table(new Map([[mid.toString('hex'),mint]])),table(new Map()),table(new Map()),
 table(new Map([[pid,proof]])),table(new Map(chain)),table(new Map([[pid,maps[5].get(pid)!]])),
 table(new Map([[wid,maps[6].get(wid)!]])),table(new Map([[pol.toString('hex'),signed]])));
 return {coin:Buffer.from(cid,'hex'),bundle:encode(result)};}
 mint(v:Cbor){const [body,sig]=fields(v,2),[net,wallet,request,amount,challenge,out,fragmentRaw,cert]=fields(body,8);check(bin(net).equals(this.network));const rid=hex(request),a=uint(amount,true),w=hex(wallet),raw=encode(v);verify(bin(at(cert,2),1,512),domain('OTC/MINT-REQUEST/v1',body),bin(sig,8,72));
 return this.db.tx(()=>{check(this.registered(cert,false)===w);const req=this.db.get('SELECT * FROM mint_requests WHERE wallet=? AND request=?',w,rid);// Unknown requests are not safe to replace: a reset may have removed a committed result.
 check(req&&req.amount===a.toString()&&bytes(req.challenge).equals(bin(challenge)));
 if(req.result){check(bytes(req.body).equals(raw),'Different request with same ID');return decode(bytes(req.result));}
 this.registered(cert);check(!this.issuancePaused(),'Issuance paused');if(req.expires<now())throw new ExpiredMintChallenge();check(a<=uint(at(this.cfg.policy,1)));check(uint(at(out,0))===a&&hex(at(out,3))===w);
 const fragment=decode(bin(fragmentRaw,1,1048576));validate('bundle',fragment);check(dict(at(fragment,0)).size===0&&dict(at(fragment,1)).size===0&&dict(at(fragment,2)).size===0);
 const hardware=this.output(out,fragment,true,bin(challenge));const total=BigInt(this.db.get('SELECT total FROM issuance WHERE wallet=?',w)?.total??'0');
 check(total+a<=this.walletBudget(w),'Demo cumulative issuance budget');
 const held=this.db.all('SELECT c.amount FROM coins c LEFT JOIN spends s ON c.id=s.coin WHERE c.wallet=? AND s.coin IS NULL',w).reduce((n,x)=>n+BigInt(x.amount),0n);check(held+a<=uint(at(this.cfg.policy,3)));
 const m=this.createMint(out,fragment,hardware);const result=rec(m.coin,m.bundle);
 this.db.run('INSERT INTO issuance(wallet,total) VALUES(?,?) ON CONFLICT(wallet) DO UPDATE SET total=excluded.total',w,(total+a).toString());
 this.db.run('UPDATE mint_requests SET body=?,result=? WHERE wallet=? AND request=?',raw,encode(result),w,rid);return result;});}
}
