import {Cbor,arr,at,bin,check,decode,dict,encode,eq,fields,hex,rec,str,table,uint} from '../protocol/cbor';
import {coinId,domain,id,names,nonce,pub,sha,sign,verify,walletId} from '../protocol/crypto';
import {validate} from '../protocol/schema';
import {Config} from './config';
import {LedgerDb} from './db';
import {attest,Hardware,ModelRule,IssuerAttestationError,UsageMode,AttestedVariant} from './attestation';
export const bytes=(x:Uint8Array)=>Buffer.from(x);
export const now=()=>Math.floor(Date.now()/1000);
export interface RegistrationAudit { wallet?:string;challenge?:string;variant?:AttestedVariant;reason?:string }
export class ExpiredMintChallenge extends Error {}
export type ModelVariant=ModelRule & {usageLimit:UsageMode;archived:boolean;revoked:boolean};
export class Issuer{
 constructor(readonly cfg:Config,readonly db:LedgerDb){db.tx(()=>{if(!db.get('SELECT version FROM trust LIMIT 1'))this.publishTrust();});}
 get network(){return this.cfg.network;}
 modelVariants():ModelVariant[]{
  const key=(m:ModelRule)=>JSON.stringify([m.brand,m.model,m.profile,m.usageLimit]);
  const rules=new Map<string,ModelVariant>();
  for(const m of this.cfg.attestation.models)rules.set(key(m),{...m,archived:false,revoked:false});
  for(const row of this.db.all('SELECT * FROM model_variants')){
   const variant:ModelVariant={brand:row.brand,model:row.model,profile:row.profile,usageLimit:row.usage,qualified:!!row.qualified,archived:!!row.archived,revoked:!!row.revoked,newKeys:!!row.new_keys&&!row.archived&&!row.revoked};
   rules.set(key(variant),variant);
  }
  return [...rules.values()];
 }
 /** Deletion is for unused, panel-managed variants only. Offline, unsynchronized evidence is not observable here. */
 variantDeleteBlock(m:Pick<ModelRule,'brand'|'model'|'profile'|'usageLimit'>):'CONFIGURED'|'REVOKED'|'REGISTERED'|'COINS'|'NOT_FOUND'|null{
  const args=[m.brand,m.model,m.profile,m.usageLimit] as const;
  if(this.cfg.attestation.models.some(x=>x.brand===m.brand&&x.model===m.model&&x.profile===m.profile&&x.usageLimit===m.usageLimit))return 'CONFIGURED';
  const row=this.db.get('SELECT revoked FROM model_variants WHERE brand=? AND model=? AND profile=? AND usage=?',...args);
  if(!row)return 'NOT_FOUND';
  if(row.revoked)return 'REVOKED';
  if(this.db.get('SELECT 1 FROM variant_registrations WHERE brand=? AND model=? AND profile=? AND usage=? LIMIT 1',...args))return 'REGISTERED';
  if(this.db.get("SELECT 1 FROM coins WHERE json_extract(hardware,'$.brand')=? AND json_extract(hardware,'$.model')=? AND json_extract(hardware,'$.profile')=? AND json_extract(hardware,'$.usageLimit')=? LIMIT 1",...args))return 'COINS';
  return null;
 }
 private recordVariantRegistration(wallet:string,h:Hardware){
  this.db.run('INSERT OR IGNORE INTO variant_registrations(wallet,brand,model,profile,usage) VALUES(?,?,?,?,?)',wallet,h.brand,h.model,h.profile,h.usageLimit);
 }
 walletBudget(wallet:string){const cap=this.issuanceBudget(),v=this.db.get('SELECT budget FROM wallet_limits WHERE wallet=?',wallet)?.budget;return v===undefined||BigInt(v)>cap?cap:BigInt(v);}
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
  const tables=['payu_mint_claims','payu_topups','registration_attempts','registration_diagnostics','variant_registrations','wallets','registration','mint_requests','nodes','coins','issuer_keys','spends','conflict_spends','links','quarantine','online_results','policies','trust','model_variants','admin_notes','wallet_limits','admin_settings','revoked_serials','outbox','chunks','reports','issuance'] as const;
  this.db.sql.exec('PRAGMA secure_delete=ON');
  const version=this.db.tx(()=>{
   const actual=this.db.all("SELECT name FROM sqlite_schema WHERE type='table' AND name NOT LIKE 'sqlite_%' AND name<>'meta'").map(x=>x.name).sort();
   check(JSON.stringify(actual)===JSON.stringify([...tables].sort()),'Reset table manifest mismatch');
   const previous=this.db.get('SELECT MAX(version) AS v FROM trust').v??0;
   for(const table of tables)this.db.run('DELETE FROM '+table);
   this.db.run("DELETE FROM sqlite_sequence WHERE name IN ('outbox','registration_attempts')");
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
 sorted(variants.filter(m=>m.revoked).map(m=>rec(m.brand,m.model,BigInt(m.profile),usage(m.usageLimit)))),
 sorted(this.db.all('SELECT id FROM wallets WHERE revoked=1').map(x=>Buffer.from(x.id,'hex'))),
 sorted(this.db.all('SELECT coin FROM quarantine').map(x=>Buffer.from(x.coin,'hex'))));
 validate('trustBody',body);const raw=encode(rec(body,sign(this.cfg.key,domain('OTC/TRUST-SIGN/v1',id(names.trust,body)))),Number(uint(at(this.cfg.policy,8))));
 this.db.run('INSERT INTO trust VALUES(?,?)',version,raw);this.db.run('INSERT INTO outbox(kind,body,created) VALUES(?,?,?)','TRUST',JSON.stringify({version}),now());return raw;
 }
 /** Bounded operational log; never retain raw attestation, request, signature or private data. */
 logRegistration(stage:string,result:string,reason:string,audit:RegistrationAudit={},source='ISSUER',declared?:{brand:string;model:string;profile:number}){
  const v=audit.variant??declared;
  this.db.run('INSERT INTO registration_attempts(created,stage,result,reason,wallet,challenge,brand,model,profile,usage,source) VALUES(?,?,?,?,?,?,?,?,?,?,?)',now(),stage,result,reason,audit.wallet??null,audit.challenge??null,v?.brand??null,v?.model??null,v?.profile??null,audit.variant?.usageLimit??null,audit.variant?'ATTESTED':source);
  this.db.run('DELETE FROM registration_attempts WHERE id <= (SELECT MAX(id)-10000 FROM registration_attempts)');
 }
 registrationDiagnostic(v:Cbor){
  const [body,sig]=fields(v,2),[network,spki,challenge,profile,reason,brand,model,evidence]=fields(body,8);
  check(bin(network).equals(this.network));const p=bin(spki,1,512),c=bin(challenge),level=Number(uint(profile)),code=str(reason,64),b=str(brand,128),m=str(model,128);
  check([1,2].includes(level)&&['MODEL_NOT_LISTED','MODEL_NOT_QUALIFIED','MODEL_REVOKED','NEW_KEYS_DISABLED','MISSING_405','INVALID_405','LOCAL_CHECK_FAILED','KEY_GENERATION_FAILED','ATTESTATION_INVALID'].includes(code));
  verify(p,domain('OTC/REGISTER-DIAGNOSTIC/v1',body),bin(sig,8,72));
  return this.db.tx(()=>{const ch=this.db.get('SELECT * FROM registration WHERE challenge=?',c.toString('hex'));check(ch&&bytes(ch.spki).equals(p)&&ch.expires>=now());
   const inserted=this.db.run('INSERT OR IGNORE INTO registration_diagnostics VALUES(?,?)',c.toString('hex'),level);if(!Number(inserted.changes))return rec(1n);
   const audit:RegistrationAudit={wallet:walletId(p).toString('hex'),challenge:c.toString('hex')};const proofs=arr(evidence,0,1);
   if(proofs.length){try{const [key,chain]=fields(proofs[0],2);const certs=arr(chain,2,32).map(x=>bin(x,1,32768)),hashes=certs.map(sha);this.freshAttestation(rec(bin(key,1,512),hashes,c),new Map(hashes.map((h,i)=>[h.toString('hex'),certs[i]])),c,x=>{audit.variant=x;});}catch{/* Diagnostic only: a refusal never registers a wallet. */}}
   this.logRegistration('LOCAL_PROFILE','REJECTED',code,audit,'CLIENT_REPORTED',{brand:b,model:m,profile:level});return rec(1n);
  });
 }
 registrationChallenge(v:Cbor,audit?:RegistrationAudit){const [network,spki,name]=fields(v,3);check(bin(network).equals(this.network));const p=bin(spki,1,512);pub(p);const n=str(name,128);
 return this.db.tx(()=>{this.db.run('DELETE FROM registration_diagnostics WHERE challenge IN (SELECT challenge FROM registration WHERE expires<?)',now());this.db.run('DELETE FROM registration WHERE expires<?',now());check(this.db.get('SELECT COUNT(*) AS n FROM registration').n<10000,'Challenge capacity');const c=nonce();if(audit){audit.wallet=walletId(p).toString('hex');audit.challenge=c.toString('hex');}this.db.run('INSERT INTO registration(challenge,spki,name,expires) VALUES(?,?,?,?)',c.toString('hex'),p,n,now()+300);return rec(c);});}
 /** Challenge-bound eligibility check: never creates wallets or issues value. */
 deviceCompatibility(v:Cbor){
 const [network,spki,challenge,evidence]=fields(v,4);
 check(bin(network).equals(this.network));const p=bin(spki,1,512),c=bin(challenge,32,32);
 const candidates=arr(evidence,0,2);
 return this.db.tx(()=>{
 const ch=this.db.get('SELECT * FROM registration WHERE challenge=?',c.toString('hex'));
 check(ch&&bytes(ch.spki).equals(p)&&ch.name==='device-compatibility'&&!ch.used&&ch.expires>=now(),'Invalid compatibility challenge');
 let compatible=false;
 for(const candidate of candidates){
  try{
   const [key,chain]=fields(candidate,2);
   const certs=arr(chain,2,32).map(x=>bin(x,1,32768)),hashes=certs.map(sha);
   this.freshAttestation(rec(bin(key,1,512),hashes,c),new Map(hashes.map((h,i)=>[h.toString('hex'),certs[i]])),c);
   compatible=true;break;
  }catch(e){if(!(e instanceof IssuerAttestationError))throw e;}
 }
 this.db.run('DELETE FROM registration WHERE challenge=?',c.toString('hex'));
 return rec(compatible?1n:0n);
 });}
 register(v:Cbor,audit?:RegistrationAudit){
 if(v instanceof Map&&v.size===5)throw new IssuerAttestationError('ATTESTATION_REQUIRED');
 const [request,sig]=fields(v,2),[network,spki,name,challenge,evidence]=fields(request,5);check(bin(network).equals(this.network));const p=bin(spki,1,512),n=str(name,128),c=bin(challenge),wid=walletId(p).toString('hex');
 verify(p,domain('OTC/REGISTER-ATTESTED/v1',request),bin(sig,8,72));if(audit){audit.wallet=wid;audit.challenge=c.toString('hex');}
 return this.db.tx(()=>{const ch=this.db.get('SELECT * FROM registration WHERE challenge=?',c.toString('hex'));if(!(ch&&bytes(ch.spki).equals(p)&&ch.name===n&&ch.expires>=now())){if(audit)audit.reason='INVALID_CHALLENGE';throw Error('Invalid challenge');}const [key,chain]=fields(evidence,2);
 const certs=arr(chain,2,32).map(x=>bin(x,1,32768)),hashes=certs.map(sha);
 const proof=rec(bin(key,1,512),hashes,c);
 const hardware=this.freshAttestation(proof,new Map(hashes.map((h,i)=>[h.toString('hex'),certs[i]])),c,v=>{if(audit)audit.variant=v;});
 const old=this.db.get('SELECT * FROM wallets WHERE id=?',wid);
 if(old){if(old.revoked&&audit)audit.reason='WALLET_REVOKED';check(!old.revoked&&old.name===n&&bytes(old.spki).equals(p));this.recordVariantRegistration(wid,hardware);return rec(decode(bytes(old.cert)),this.trust());}
 check(!ch.used);const body=rec(1n,this.network,p,1n,n);const cert=rec(...fields(body,5),sign(this.cfg.key,domain('OTC/WALLET-CERT/v1',body)));this.db.run('INSERT INTO wallets(id,spki,cert,name) VALUES(?,?,?,?)',wid,p,encode(cert),n);this.recordVariantRegistration(wid,hardware);this.db.run('UPDATE registration SET used=1 WHERE challenge=?',c.toString('hex'));return rec(cert,this.trust());});}
 mintChallenge(v:Cbor){const [body,sig,cert]=fields(v,3),[net,wallet,request,amount,topup]=fields(body,body instanceof Map&&body.size===5?5:4);const paidId=topup===undefined?undefined:hex(topup);const freeMock=this.cfg.attestation.mock&&!this.cfg.payu;check(bin(net).equals(this.network));const a=uint(amount,true);check(a<=uint(at(this.cfg.policy,1)));const rid=hex(request);
 verify(bin(at(cert,2),1,512),domain('OTC/MINT-CHALLENGE/v1',body),bin(sig,8,72));
 return this.db.tx(()=>{const w=this.registered(cert);check(hex(wallet)===w);const old=this.db.get('SELECT * FROM mint_requests WHERE wallet=? AND request=?',w,rid);if(old){check(old.amount===a.toString()&&(old.result||old.expires>=now()));const claim=this.db.get('SELECT topup FROM payu_mint_claims WHERE wallet=? AND request=?',w,rid);check((claim?.topup??undefined)===paidId);if(!old.result&&!freeMock){check(this.cfg.payu&&paidId,'PayU top-up required');this.paidTopup(w,paidId,a);}return rec(bin(request),bytes(old.challenge));}
 if(!freeMock||paidId!==undefined){check(this.cfg.payu&&paidId,'PayU top-up required');this.paidTopup(w,paidId,a);}
 check(this.db.get('SELECT COUNT(*) AS n FROM mint_requests WHERE wallet=? AND result IS NULL AND expires>=?',w,now()).n<32);const c=nonce();this.db.run('INSERT INTO mint_requests(wallet,request,amount,challenge,expires) VALUES(?,?,?,?,?)',w,rid,a.toString(),c,now()+300);if(paidId!==undefined)this.db.run('INSERT INTO payu_mint_claims VALUES(?,?,?)',w,rid,paidId);return rec(bin(request),c);});}
 /** Only a confirmed, unconsumed sandbox order of the exact wallet and amount funds ISSUE. */
 paidTopup(wallet:string,id:string,amount:bigint){
  const row=this.db.get('SELECT * FROM payu_topups WHERE id=? AND wallet=?',id,wallet);
  check(row&&row.state==='COMPLETED'&&row.amount===amount.toString()&&row.pos_id===this.cfg.payu?.posId&&row.provider_order,'Confirmed PayU top-up required');
  return row;
 }
 /** Shared current-policy gate for registration, ISSUE and REFRESH. */
 freshAttestation(proof:Cbor,certs:Map<string,Cbor>,challenge:Buffer,observe?:(variant:AttestedVariant)=>void):Hardware{
  try {
   check(arr(at(proof,1)).length<=Number(uint(at(this.cfg.policy,6))));
   const models=this.modelVariants();
   const h=attest(proof,certs,challenge,{...this.cfg.attestation,models},true,observe);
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
 permitted(h:Hardware){return (h.usageLimit==='hardware'||h.usageLimit==='software')&&!this.db.get('SELECT 1 FROM model_variants WHERE brand=? AND model=? AND profile=? AND revoked=1 AND usage=?',h.brand,h.model,h.profile,h.usageLimit)&&!h.serials.some(s=>this.db.get('SELECT 1 FROM revoked_serials WHERE serial=?',s));}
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
 this.registered(cert);const claim=this.db.get('SELECT topup FROM payu_mint_claims WHERE wallet=? AND request=?',w,rid);if(!this.cfg.attestation.mock||this.cfg.payu||claim){check(claim&&this.cfg.payu,'PayU top-up required');this.paidTopup(w,claim.topup,a);}check(!this.issuancePaused(),'Issuance paused');if(req.expires<now())throw new ExpiredMintChallenge();check(a<=uint(at(this.cfg.policy,1)));check(uint(at(out,0))===a&&hex(at(out,3))===w);
 const fragment=decode(bin(fragmentRaw,1,1048576));validate('bundle',fragment);check(dict(at(fragment,0)).size===0&&dict(at(fragment,1)).size===0&&dict(at(fragment,2)).size===0);
 const hardware=this.output(out,fragment,true,bin(challenge));const total=BigInt(this.db.get('SELECT total FROM issuance WHERE wallet=?',w)?.total??'0');
 check(total+a<=this.walletBudget(w),'Demo cumulative issuance budget');
 const held=this.db.all('SELECT c.amount FROM coins c LEFT JOIN spends s ON c.id=s.coin WHERE c.wallet=? AND s.coin IS NULL',w).reduce((n,x)=>n+BigInt(x.amount),0n);check(held+a<=uint(at(this.cfg.policy,3)));
 const m=this.createMint(out,fragment,hardware);const result=rec(m.coin,m.bundle);
 if(claim)check(Number(this.db.run("UPDATE payu_topups SET state='CONSUMED',consumed_request=?,updated=? WHERE id=? AND wallet=? AND state='COMPLETED'",rid,now(),claim.topup,w).changes)===1,'PayU top-up already consumed');
 this.db.run('INSERT INTO issuance(wallet,total) VALUES(?,?) ON CONFLICT(wallet) DO UPDATE SET total=excluded.total',w,(total+a).toString());
 this.db.run('UPDATE mint_requests SET body=?,result=? WHERE wallet=? AND request=?',raw,encode(result),w,rid);return result;});}
}
