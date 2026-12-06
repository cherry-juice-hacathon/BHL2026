import {generateKeyPairSync,KeyObject,createHash} from 'node:crypto';
import {mkdtempSync,readFileSync,rmSync,writeFileSync} from 'node:fs';
import {tmpdir} from 'node:os';
import {join} from 'node:path';
import {execFileSync} from 'node:child_process';
import {Cbor,arr,at,bin,decode,dict,encode,eq,fields,rec,table,uint} from '../protocol/cbor';
import {domain,id,names,nonce,sha,sign,walletId,verify} from '../protocol/crypto';
import {Config} from '../issuer/config';
import {LedgerDb} from '../issuer/db';
import {Issuer,ExpiredMintChallenge} from '../issuer/issuer';
import {PayuTopups,validNotification,sandboxCheckoutUrl} from '../issuer/payu';
import {Settlement} from './settlement';
import {Test} from '@nestjs/testing';
import {raw,json} from 'express';
import {IssuerController} from '../issuer/issuer.controller';
import {SettlementController} from './settlement.controller';
import {AdminController} from '../admin/admin.controller';
import {AdminWebController} from '../admin/admin-web.controller';
const kp=()=>generateKeyPairSync('ec',{namedCurve:'prime256v1'});
const spki=(k:KeyObject)=>k.export({format:'der',type:'spki'}) as Buffer;
const tlv=(tag:Buffer|number,body:Buffer)=>Buffer.concat([typeof tag==='number'?Buffer.from([tag]):tag,body.length<128?Buffer.from([body.length]):body.length<256?Buffer.from([0x81,body.length]):Buffer.from([0x82,body.length>>8,body.length&255]),body]);
const seq=(...v:Buffer[])=>tlv(0x30,Buffer.concat(v));
const integer=(n:number)=>{let h=n.toString(16);if(h.length%2)h='0'+h;let b=Buffer.from(h,'hex');if(b[0]&128)b=Buffer.concat([Buffer.from([0]),b]);return tlv(2,b);};
const oct=(b:Buffer)=>tlv(4,b);
const tag=(n:number,b:Buffer)=>{const a:number[]=[n&127];while((n>>=7)>0)a.unshift((n&127)|128);return tlv(a.length===1&&a[0]<31?0xa0+a[0]:Buffer.from([0xbf,...a]),b);};
const set=(n:number)=>tlv(0x31,integer(n));
const enum1=Buffer.from([10,1,1]),enum0=Buffer.from([10,1,0]);
let dir:string,db:LedgerDb;
afterEach(()=>{db?.sql.close();if(dir)rmSync(dir,{recursive:true,force:true});});
function fixture(softwareLimit=false,limit:number|null=1,duplicate=false){
 dir=mkdtempSync(join(tmpdir(),'otc-mock-'));const issuerKey=kp();const pin=spki(issuerKey.publicKey);
 const network=id('OTC/MOCK-NETWORK/v1',pin);
 const openssl=(...args:string[])=>execFileSync('openssl',args,{cwd:dir,stdio:'ignore'});
 openssl('req','-x509','-newkey','ec','-pkeyopt','ec_paramgen_curve:prime256v1','-nodes','-keyout','root.key','-out','root.pem','-days','2','-subj','/CN=OTC MOCK ONLY','-addext','basicConstraints=critical,CA:TRUE,pathlen:0','-addext','keyUsage=critical,keyCertSign');
 openssl('x509','-in','root.pem','-outform','DER','-out','root.der');const root=readFileSync(join(dir,'root.der'));
 const cfg:Config={network,key:issuerKey.privateKey,spki:pin,database:join(dir,'ledger.sqlite'),adminToken:'mock-only-token-not-for-production',issueBudget:50000n,
 policy:rec(1n,20000n,8n,50000n,262144n,128n,8n,604800n,65536n,86400n),
 attestation:{roots:[root],models:[{brand:'fixture',model:'mock',profile:1,usageLimit:'hardware',newKeys:true,qualified:true},{brand:'fixture',model:'mock',profile:1,usageLimit:'software',newKeys:true,qualified:true},{brand:'Xiaomi',model:'24129PN74G',profile:1,usageLimit:'hardware',newKeys:false,qualified:false}],minPatch:202601,allowExperimental:false,skewSeconds:0,mock:true}};
 db=new LedgerDb(cfg);const issuer=new Issuer(cfg,db),settlement=new Settlement(issuer),wallet=kp(),wp=spki(wallet.publicKey),wid=walletId(wp);
 // Registration uses its own valid disposable attestation, independent of mint tag-405 tests.
 let registrationSerial=100;
 function registrationRequest(owner:ReturnType<typeof kp>,name:string,ch:Buffer,brand='fixture',model='mock',proofChallenge=ch,usage:'hardware'|'software'='hardware',profile=1){
  const p=spki(owner.publicKey),probe=kp(),probeSpki=spki(probe.publicKey);
  writeFileSync(join(dir,'probe.key'),probe.privateKey.export({format:'pem',type:'pkcs8'}));
  openssl('req','-new','-key','probe.key','-out','probe.csr','-subj','/CN=MOCK registration probe');
  const boot=seq(oct(Buffer.alloc(32)),Buffer.from([1,1,255]),enum0,oct(Buffer.alloc(32)));
  const hw=seq(tag(1,set(2)),tag(2,integer(3)),tag(3,integer(256)),tag(5,set(4)),tag(10,integer(1)),...(usage==='hardware'?[tag(405,integer(1))]:[]),tag(702,integer(0)),tag(704,boot),tag(706,integer(202601)),tag(710,oct(Buffer.from(brand))),tag(717,oct(Buffer.from(model))));
  const level=Buffer.from([10,1,profile]);const description=seq(integer(300),level,integer(300),level,oct(proofChallenge),oct(Buffer.alloc(0)),usage==='software'?seq(tag(405,integer(1))):seq(),hw);
  writeFileSync(join(dir,'probe.cnf'),'basicConstraints=critical,CA:FALSE\nkeyUsage=critical,digitalSignature\n1.3.6.1.4.1.11129.2.1.17=DER:'+description.toString('hex')+'\n');
  openssl('x509','-req','-in','probe.csr','-CA','root.pem','-CAkey','root.key','-set_serial',String(++registrationSerial),'-days','2','-extfile','probe.cnf','-outform','DER','-out','probe.der');
  const body=rec(network,p,name,ch,rec(probeSpki,[readFileSync(join(dir,'probe.der')),root]));
  return rec(body,sign(owner.privateKey,domain('OTC/REGISTER-ATTESTED/v1',body)));
 }
 const reg=issuer.registrationChallenge(rec(network,wp,'mock wallet'));const c=bin(at(reg,0));
 const response=issuer.register(registrationRequest(wallet,'mock wallet',c));
 const cert=at(response,0),request=nonce(),amount=10000n;
 const cb=rec(network,wid,request,amount),challenge=bin(at(issuer.mintChallenge(rec(cb,sign(wallet.privateKey,domain('OTC/MINT-CHALLENGE/v1',cb)),cert)),1));
 const coin=kp(),cp=spki(coin.publicKey);
 writeFileSync(join(dir,'coin.key'),coin.privateKey.export({format:'pem',type:'pkcs8'}));
 openssl('req','-new','-key','coin.key','-out','coin.csr','-subj','/CN=MOCK coin');
 const boot=seq(oct(Buffer.alloc(32)),Buffer.from([1,1,255]),enum0,oct(Buffer.alloc(32)));
 const hw=seq(tag(1,set(2)),tag(2,integer(3)),tag(3,integer(256)),tag(5,set(4)),tag(10,integer(1)),...(limit!==null&&(!softwareLimit||duplicate)?[tag(405,integer(limit))]:[]),tag(702,integer(0)),tag(704,boot),tag(706,integer(202601)),tag(710,oct(Buffer.from('fixture'))),tag(717,oct(Buffer.from('mock'))));
 const description=seq(integer(300),enum1,integer(300),enum1,oct(challenge),oct(Buffer.alloc(0)),softwareLimit&&limit!==null?seq(tag(405,integer(limit))):seq(),hw);
 writeFileSync(join(dir,'ext.cnf'),'basicConstraints=critical,CA:FALSE\nkeyUsage=critical,digitalSignature\n1.3.6.1.4.1.11129.2.1.17=DER:'+description.toString('hex')+'\n');
 openssl('x509','-req','-in','coin.csr','-CA','root.pem','-CAkey','root.key','-set_serial','2','-days','2','-extfile','ext.cnf','-outform','DER','-out','coin.der');
 const leaf=readFileSync(join(dir,'coin.der')),proof=rec(cp,[sha(leaf),sha(root)],challenge),pid=id(names.proof,proof),bindingBody=rec(1n,network,cp,pid,wid,challenge),binding=rec(bindingBody,sign(wallet.privateKey,domain('OTC/BIND/v1',bindingBody))),out=rec(amount,cp,pid,wid);
 const tab=(entries:[Buffer,Cbor][]=[])=>table(new Map(entries.map(([k,v])=>[k.toString('hex'),v])));
 const fragment=rec(tab(),tab(),tab(),tab([[pid,proof]]),tab([[sha(leaf),leaf],[sha(root),root]]),tab([[pid,binding]]),tab([[wid,cert]]),tab());
 const mb=rec(network,wid,request,amount,challenge,out,encode(fragment),cert),mintRequest=rec(mb,sign(wallet.privateKey,domain('OTC/MINT-REQUEST/v1',mb)));
 const minted=issuer.mint(mintRequest),cid=bin(at(minted,0)),bundle=decode(bin(at(minted,1),1,1048576));
 expect(eq(issuer.mint(mintRequest),minted)).toBe(true);
 const redeem=()=>{const body=rec(1n,network,cid,wid,nonce()),rid=id(names.redeem,body);return rec(body,sign(coin.privateKey,domain('OTC/REDEEM/v1',rid,cid)));};
 const report=(requests:Cbor[],refreshes:Cbor[]=[],graph:Cbor=bundle)=>{const body=rec(1n,network,cert,graph,requests,refreshes,1n);const raw=encode(rec(body,sign(wallet.privateKey,domain('OTC/SETTLEMENT/v1',sha(encode(body))))));const h=sha(raw);for(let i=0,n=Math.ceil(raw.length/32768);i<n;i++)settlement.chunk(rec(h,BigInt(i),BigInt(n),raw.subarray(i*32768,(i+1)*32768)));const q=rec(1n,network,wid,h);return rec(q,sign(wallet.privateKey,domain('OTC/SETTLEMENT-QUERY/v1',q)),cert);};
 function target(ch:Buffer,owner=wallet,ownerCert=cert,ownerId=wid){
  const k=kp(),pk=spki(k.publicKey);writeFileSync(join(dir,'target.key'),k.privateKey.export({format:'pem',type:'pkcs8'}));
  openssl('req','-new','-key','target.key','-out','target.csr','-subj','/CN=MOCK target');
  const desc=seq(integer(300),enum1,integer(300),enum1,oct(ch),oct(Buffer.alloc(0)),softwareLimit&&limit!==null?seq(tag(405,integer(limit))):seq(),hw);
  writeFileSync(join(dir,'target.cnf'),'basicConstraints=critical,CA:FALSE\nkeyUsage=critical,digitalSignature\n1.3.6.1.4.1.11129.2.1.17=DER:'+desc.toString('hex')+'\n');
  openssl('x509','-req','-in','target.csr','-CA','root.pem','-CAkey','root.key','-set_serial',String(++targetSerial),'-days','2','-extfile','target.cnf','-outform','DER','-out','target.der');
  const leaf=readFileSync(join(dir,'target.der')),p=rec(pk,[sha(leaf),sha(root)],ch),pid=id(names.proof,p),bb=rec(1n,network,pk,pid,ownerId,ch),binding=rec(bb,sign(owner.privateKey,domain('OTC/BIND/v1',bb)));
  return {k,pk,p,pid,binding,leaf,ownerCert,ownerId};
 }
 let targetSerial=2;
 function refresh(wrongChallenge=false){
  const n=nonce(),ch=id('OTC/REFRESH-KEY/v1',network,cid,n),t=target(wrongChallenge?nonce():ch);
  const b=rec(1n,network,cid,t.pk,t.p,t.binding,n),rid=id(names.refresh,b),req=rec(b,sign(coin.privateKey,domain('OTC/REFRESH/v1',rid,cid)));
  const m=fields(bundle,8).map(dict);m[3].set(t.pid.toString('hex'),t.p);m[4].set(sha(t.leaf).toString('hex'),t.leaf);m[5].set(t.pid.toString('hex'),t.binding);
  return {req,graph:rec(...m.map(table)),rid};
 }
 function conflictingTx(){
  const receiver=kp(),rp=spki(receiver.publicKey),rwid=walletId(rp),rc=bin(at(issuer.registrationChallenge(rec(network,rp,'mock receiver')),0));
  const rcert=at(issuer.register(registrationRequest(receiver,'mock receiver',rc)),0);
  const m=fields(bundle,8).map(dict),policy=id(names.policy,cfg.policy),ids:Buffer[]=[];
  m[6].set(rwid.toString('hex'),rcert);
  for(let i=0;i<2;i++){
   const t=target(nonce(),receiver,rcert,rwid),ob=rec(1n,network,nonce(),amount,nonce(),t.pk,t.pid,rwid),oid=id(names.offer,ob),offer=rec(ob,rcert,sign(receiver.privateKey,domain('OTC/OFFER-SIGN/v1',oid)));
   const txBody=rec(1n,network,'OTC-TEST',oid,nonce(),policy,[cid],[rec(amount,t.pk,t.pid,rwid)]),txid=id(names.tx,txBody);
   const tx=rec(txBody,[rec(cid,sign(coin.privateKey,domain('OTC/SPEND/v1',txid,cid)))]);
   m[1].set(txid.toString('hex'),tx);m[2].set(oid.toString('hex'),offer);m[3].set(t.pid.toString('hex'),t.p);m[4].set(sha(t.leaf).toString('hex'),t.leaf);m[5].set(t.pid.toString('hex'),t.binding);ids.push(id('OTC/OUT/v1',txid,0n));
  }
  return {graph:rec(...m.map(table)),ids};
 }
 return {issuer,settlement,redeem,report,cid,wid,pin,cert,network,refresh,conflictingTx,mintRequest,minted,request,wallet,amount,registrationRequest};

}
test('isolated MOCK: two valid spends in one report block both, quarantine and revoke',()=>{
 const f=fixture(),query=f.report([f.redeem(),f.redeem()]),result=f.settlement.result(query),body=at(result,0);
 verify(f.pin,domain('OTC/SETTLEMENT-RESULT/v1',body),bin(at(result,1),8,72));
 const entries=at(body,4) as Cbor[];expect(entries.map(x=>uint(at(x,3)))).toEqual([2n,2n]);
 expect(db.get('SELECT COUNT(*) AS n FROM conflict_spends').n).toBe(1);
 expect(db.get('SELECT revoked FROM wallets WHERE id=?',f.wid.toString('hex')).revoked).toBe(1);
 expect(db.get('SELECT COUNT(*) AS n FROM quarantine').n).toBe(1);
 expect(eq(at(at(f.settlement.result(query),0),4),entries)).toBe(true);
 expect(db.get('SELECT COUNT(*) AS n FROM conflict_spends').n).toBe(1);
},30000);
test('late conflict never repeats or reverses original successful redemption',()=>{
 const f=fixture(),q=f.report([f.redeem()]),original=f.settlement.result(q);expect(uint(at((at(at(original,0),4) as Cbor[])[0],3))).toBe(1n);
 const later=f.settlement.result(f.report([f.redeem()]));expect(uint(at((at(at(later,0),4) as Cbor[])[0],3))).toBe(2n);
 expect(eq(at(at(f.settlement.result(q),0),4),at(at(original,0),4))).toBe(true);
},30000);

test('refresh preserves value; later conflict quarantines refreshed descendant',()=>{
 const f=fixture(),refresh=f.refresh(),q=f.report([],[refresh.req],refresh.graph),response=f.settlement.result(q),entry=arr(at(at(response,0),4))[0];
 expect(uint(at(entry,3))).toBe(1n);const mintBundle=decode(bin(at(entry,4),1,1048576));const mint=[...dict(at(mintBundle,0)).values()][0],body=at(mint,0);
 expect(uint(at(body,5))).toBe(2n);expect(bin(at(body,6))).toEqual(f.cid);expect(uint(at(arr(at(body,8))[0],0))).toBe(10000n);
 const refreshed=db.get('SELECT child FROM links WHERE parent=?',f.cid.toString('hex')).child;
 const later=f.settlement.result(f.report([f.redeem()]));expect(uint(at(arr(at(at(later,0),4))[0],3))).toBe(2n);
 expect(db.get('SELECT coin FROM quarantine WHERE coin=?',refreshed)).toBeDefined();
 expect(eq(at(at(f.settlement.result(q),0),4),at(at(response,0),4))).toBe(true);
},30000);
test('valid old signature with invalid refresh target is recorded as a spend',()=>{
 const f=fixture(),refresh=f.refresh(true),result=f.settlement.result(f.report([],[refresh.req],refresh.graph));
 expect(uint(at(arr(at(at(result,0),4))[0],3))).toBe(2n);
 expect(db.get('SELECT spend FROM spends WHERE coin=?',f.cid.toString('hex')).spend).toBe(refresh.rid.toString('hex'));
},30000);
test('two signed offline transactions quarantine both output branches',()=>{
 const f=fixture(),conflict=f.conflictingTx();f.settlement.result(f.report([],[],conflict.graph));
 expect(db.get('SELECT COUNT(*) AS n FROM conflict_spends').n).toBe(1);
 for(const cid of conflict.ids)expect(db.get('SELECT coin FROM quarantine WHERE coin=?',cid.toString('hex'))).toBeDefined();
},30000);
test('HTTP returns real CBOR and admin rejects unauthenticated access',async()=>{
 const f=fixture();const module=await Test.createTestingModule({controllers:[IssuerController,SettlementController,AdminController],providers:[{provide:Issuer,useValue:f.issuer},{provide:Settlement,useValue:f.settlement}]}).compile();
 const app=module.createNestApplication({bodyParser:false,logger:false});
 app.use(raw({type:'application/cbor',limit:'1mb'}));app.use(json({type:'application/json',limit:'16kb'}));
 try{
  await app.listen(0,'127.0.0.1');const url=await app.getUrl();
  const wallet=kp(),pk=spki(wallet.publicKey);const res=await fetch(url+'/v1/wallet/challenge',{method:'POST',headers:{'content-type':'application/cbor'},body:new Uint8Array(encode(rec(f.network,pk,'HTTP mock')))});
  expect(res.status).toBe(201);expect(res.headers.get('content-type')).toContain('application/cbor');
  const challenge=bin(at(decode(Buffer.from(await res.arrayBuffer())),0));
  const registered=await fetch(url+'/v1/wallet/register',{method:'POST',headers:{'content-type':'application/cbor'},body:new Uint8Array(encode(f.registrationRequest(wallet,'HTTP mock',challenge)))});
  expect(registered.status).toBe(201);const reply=decode(Buffer.from(await registered.arrayBuffer()));expect(f.issuer.walletCert(at(reply,0))).toBe(walletId(pk).toString('hex'));
  const bad=kp(),badPk=spki(bad.publicKey),badName='Xiaomi denied';
  const bc=bin(at(f.issuer.registrationChallenge(rec(f.network,badPk,badName)),0));
  const denied=await fetch(url+'/v1/wallet/register',{method:'POST',headers:{'content-type':'application/cbor'},body:new Uint8Array(encode(f.registrationRequest(bad,badName,bc,'Xiaomi','24129PN74G')))});
  expect(denied.status).toBe(400);expect((await denied.json()).code).toBe('MODEL_NOT_QUALIFIED');
  expect(db.get('SELECT * FROM wallets WHERE id=?',walletId(badPk).toString('hex'))).toBeUndefined();
  const post=(route:string,v:Cbor)=>fetch(url+'/v1/wallet/'+route,{method:'POST',headers:{'content-type':'application/cbor'},body:new Uint8Array(encode(v))});
  const proof=at(at(f.registrationRequest(bad,badName,bc,'Xiaomi','24129PN74G'),0),4);
  const diagnostic=rec(f.network,badPk,bc,1n,'MODEL_NOT_QUALIFIED','untrusted-brand','untrusted-model',[proof]);
  const signed=rec(diagnostic,sign(bad.privateKey,domain('OTC/REGISTER-DIAGNOSTIC/v1',diagnostic)));
  expect((await post('diagnostic',signed)).status).toBe(201);
  expect((await post('diagnostic',signed)).status).toBe(201);
  const local=rec(f.network,badPk,bc,2n,'KEY_GENERATION_FAILED','Xiaomi','24129PN74G',[]);
  expect((await post('diagnostic',rec(local,sign(bad.privateKey,domain('OTC/REGISTER-DIAGNOSTIC/v1',local))))).status).toBe(201);
  expect((await post('diagnostic',rec(local,sign(wallet.privateKey,domain('OTC/REGISTER-DIAGNOSTIC/v1',local))))).status).toBe(400);
  const malformed=await fetch(url+'/v1/wallet/register',{method:'POST',headers:{'content-type':'application/cbor'},body:new Uint8Array([255])});expect(malformed.status).toBe(400);
  const attempts=db.all('SELECT * FROM registration_attempts ORDER BY id');
  expect(attempts.map(x=>[x.stage,x.result,x.reason])).toEqual([
   ['CHALLENGE','SUCCESS','CHALLENGE_ISSUED'],['REGISTER','SUCCESS','REGISTERED'],
   ['REGISTER','REJECTED','MODEL_NOT_QUALIFIED'],['LOCAL_PROFILE','REJECTED','MODEL_NOT_QUALIFIED'],
   ['LOCAL_PROFILE','REJECTED','KEY_GENERATION_FAILED'],['REGISTER','REJECTED','INVALID_REQUEST']]);
  expect(attempts[2]).toMatchObject({brand:'Xiaomi',model:'24129PN74G',profile:1,usage:'hardware',source:'ATTESTED'});
  expect(attempts[3]).toMatchObject({brand:'Xiaomi',model:'24129PN74G',source:'ATTESTED'});
  expect(attempts[4]).toMatchObject({profile:2,usage:null,source:'CLIENT_REPORTED'});
  expect(db.get('SELECT * FROM wallets WHERE id=?',walletId(badPk).toString('hex'))).toBeUndefined();
  expect((await fetch(url+'/v1/admin/summary')).status).toBe(401);
  const summary=await fetch(url+'/v1/admin/summary',{headers:{authorization:'Bearer '+f.issuer.cfg.adminToken}});expect(summary.status).toBe(200);expect((await summary.json()).mode).toBe('MOCK');
 }finally{await app.close();}
},30000);

 test('software-enforced tag 405 permits mint and historical settlement verification',()=>{
 const f=fixture(true),result=f.settlement.result(f.report([f.redeem()]));
 expect(uint(at(arr(at(at(result,0),4))[0],3))).toBe(1n);
 expect(db.get('SELECT COUNT(*) AS n FROM conflict_spends').n).toBe(0);
 },30000);

 test.each([[true,2,false],[false,null,false],[true,1,true]] as [boolean,number|null,boolean][])('invalid 405 rejects mint (%s,%s,%s)',(software,limit,duplicate)=>{
 expect(()=>fixture(software,limit,duplicate)).toThrow();
 },30000);

test('web admin password, session, CSRF and audited controls',async()=>{
 const f=fixture();f.issuer.cfg.adminPassword='separate-test-password-123';
 const module=await Test.createTestingModule({controllers:[AdminWebController,AdminController],providers:[{provide:Issuer,useValue:f.issuer}]}).compile();
 const app=module.createNestApplication({bodyParser:false,logger:false});
 app.use(json({type:'application/json',limit:'16kb'}));
 try{
  await app.listen(0,'127.0.0.1');const url=await app.getUrl();
  const home=await fetch(url+'/admin');expect(home.status).toBe(200);expect(await home.text()).toContain('UnplugPay');expect(home.headers.get('content-security-policy')).toContain("frame-ancestors 'none'");
  expect((await fetch(url+'/admin/api/data/summary')).status).toBe(401);
  const login=await fetch(url+'/admin/api/login',{method:'POST',headers:{'content-type':'application/json','x-unplugpay-admin':'1'},body:JSON.stringify({password:f.issuer.cfg.adminPassword})});
  expect(login.status).toBe(200);const cookie=login.headers.get('set-cookie')!;expect(cookie).toContain('HttpOnly');expect(cookie).toContain('Secure');expect(cookie).toContain('SameSite=Strict');
  const sessionCookie=cookie.split(';')[0],csrf=(await login.json()).csrf;
  expect((await fetch(url+'/admin/api/data/registration_attempts')).status).toBe(401);
  f.issuer.logRegistration('REGISTER','REJECTED','MODEL_NOT_LISTED');
  f.issuer.logRegistration('CHALLENGE','SUCCESS','CHALLENGE_ISSUED');
  const logPage=await fetch(url+'/admin/api/data/registration_attempts',{headers:{cookie:sessionCookie}});
  expect(logPage.status).toBe(200);const logRows=await logPage.json();
  expect(logRows.map((x:any)=>x.reason)).toEqual(['CHALLENGE_ISSUED','MODEL_NOT_LISTED']);
  const older=await fetch(url+'/admin/api/data/registration_attempts?after='+logRows[0].id,{headers:{cookie:sessionCookie}});
  expect((await older.json()).map((x:any)=>x.reason)).toEqual(['MODEL_NOT_LISTED']);

  const action=(body:unknown,token=csrf)=>fetch(url+'/admin/api/action',{method:'POST',headers:{cookie:sessionCookie,'content-type':'application/json','x-csrf-token':token},body:JSON.stringify(body)});
  expect((await action({action:'issuance',paused:true,budget:'10000'},'invalid')).status).toBe(403);
  expect(f.issuer.issuancePaused()).toBe(false);
  expect((await action({action:'issuance',paused:true,budget:'10000'})).status).toBe(200);
  expect(f.issuer.issuancePaused()).toBe(true);expect(f.issuer.issuanceBudget()).toBe(10000n);
  expect((await action({action:'issuance',paused:false,budget:'50001'})).status).toBe(400);
  const model=f.issuer.cfg.attestation.models[0],hardware={brand:model.brand,model:model.model,profile:model.profile,usageLimit:'hardware'};const version=db.get('SELECT MAX(version) AS n FROM trust').n;
  const hw=()=>f.issuer.modelVariants().find(m=>m.brand===model.brand&&m.model===model.model&&m.profile===model.profile&&m.usageLimit==='hardware')!;
  const sw=()=>f.issuer.modelVariants().find(m=>m.brand===model.brand&&m.model===model.model&&m.profile===model.profile&&m.usageLimit==='software')!;
  expect((await action({action:'variant_save',...hardware,enabled:false})).status).toBe(200);
  expect(hw().newKeys).toBe(false);expect(sw().newKeys).toBe(true);
  expect((await action({action:'variant_save',...hardware,enabled:true})).status).toBe(200);
  expect(hw().newKeys).toBe(true);expect(db.get('SELECT MAX(version) AS n FROM trust').n).toBe(version+2);
  expect((await action({action:'revoke',kind:'wallet',wallet:f.wid.toString('hex')})).status).toBe(200);
  expect(db.get('SELECT revoked FROM wallets WHERE id=?',f.wid.toString('hex')).revoked).toBe(1);
  expect(db.get("SELECT COUNT(*) AS n FROM outbox WHERE kind='ADMIN_ACTION'").n).toBe(3);
  const fresh={brand:'samsung',model:'SM-S911B',profile:1,usageLimit:'hardware'};
  expect((await action({action:'variant_save',...fresh,enabled:true},'invalid')).status).toBe(403);
  expect((await action({action:'variant_save',...fresh,enabled:true})).status).toBe(200);
  const find=()=>f.issuer.modelVariants().find(m=>m.brand===fresh.brand&&m.model===fresh.model&&m.profile===fresh.profile&&m.usageLimit===fresh.usageLimit)!;
  expect(find().qualified).toBe(true);expect(find().newKeys).toBe(true);
  expect(f.issuer.modelVariants().filter(m=>m.brand===fresh.brand)).toHaveLength(1);
  const listed=await fetch(url+'/admin/api/data/models',{headers:{cookie:sessionCookie}});expect((await listed.json()).some((m:any)=>m.brand==='samsung'&&m.newKeys&&m.usageLimit==='hardware')).toBe(true);
  expect((await action({action:'variant_archive',...fresh})).status).toBe(200);
  expect(find().archived).toBe(true);expect(find().newKeys).toBe(false);expect(find().qualified).toBe(true);
  expect((await action({action:'variant_save',...fresh,usageLimit:undefined,enabled:true})).status).toBe(400);
  expect((await action({action:'model_save',...fresh,qualified:true,enabled:true})).status).toBe(400);
  expect((await action({action:'variant_save',...fresh,enabled:true})).status).toBe(200);
  expect(find().archived).toBe(false);expect(find().newKeys).toBe(true);
  const reopened=new Issuer(f.issuer.cfg,db);expect(reopened.modelVariants().some(m=>m.brand===fresh.brand)).toBe(true);
  expect((await action({action:'variant_save',...fresh,usageLimit:'software',enabled:true})).status).toBe(200);
  expect((await action({action:'revoke',kind:'model',...fresh})).status).toBe(200);
  expect(find().revoked).toBe(true);
  expect(f.issuer.modelVariants().find(m=>m.brand===fresh.brand&&m.usageLimit==='software')?.newKeys).toBe(true);
  expect((await action({action:'variant_save',...fresh,enabled:true})).status).toBe(400);
  // Permanent revocation cannot be erased by deleting and recreating the profile.
  const rejected=await action({action:'variant_delete',...fresh});expect(rejected.status).toBe(409);expect((await rejected.json()).reason).toBe('REVOKED');
  expect((await action({action:'variant_delete',...hardware})).status).toBe(409);
  const unused={brand:'unused',model:'typo',profile:2,usageLimit:'hardware'};
  const sibling={...unused,usageLimit:'software'};
  expect((await action({action:'variant_save',...unused,enabled:true})).status).toBe(200);
  expect((await action({action:'variant_save',...sibling,enabled:true})).status).toBe(200);
  const modelsBefore=await (await fetch(url+'/admin/api/data/models',{headers:{cookie:sessionCookie}})).json();
  expect(modelsBefore.find((m:any)=>m.brand==='unused'&&m.usageLimit==='hardware').deleteBlock).toBeNull();
  const beforeDelete=db.get('SELECT MAX(version) AS n FROM trust').n;
  expect((await action({action:'variant_delete',...unused},'invalid')).status).toBe(403);
  expect((await action({action:'variant_delete',...unused})).status).toBe(200);
  expect(f.issuer.modelVariants().some(m=>m.brand==='unused'&&m.usageLimit==='hardware')).toBe(false);
  expect(f.issuer.modelVariants().some(m=>m.brand==='unused'&&m.usageLimit==='software')).toBe(true);
  expect(db.get('SELECT MAX(version) AS n FROM trust').n).toBe(beforeDelete+1);
  expect(arr(at(at(decode(f.issuer.trust()),0),6)).some(x=>at(x,0)==='unused'&&uint(at(x,4))===1n)).toBe(false);
  expect((await action({action:'variant_delete',...unused})).status).toBe(409);
  // Registration alone permanently protects a variant even with zero minted coins.
  const owner=kp(),ownerPk=spki(owner.publicKey),name='registered only',ch=bin(at(f.issuer.registrationChallenge(rec(f.network,ownerPk,name)),0));
  const req=f.registrationRequest(owner,name,ch,sibling.brand,sibling.model,ch,'software',2);
  f.issuer.register(req);f.issuer.register(req);
  expect(db.get('SELECT COUNT(*) AS n FROM variant_registrations WHERE brand=?','unused').n).toBe(1);
  db.run('DELETE FROM registration WHERE challenge=?',ch.toString('hex'));
  const registeredDelete=await action({action:'variant_delete',...sibling});
  expect(registeredDelete.status).toBe(409);expect((await registeredDelete.json()).reason).toBe('REGISTERED');
  const wallet=f.wid.toString('hex'),coin=f.cid.toString('hex');
  expect((await action({action:'wallet_budget',wallet,budget:'0'})).status).toBe(200);expect(f.issuer.walletBudget(wallet)).toBe(0n);
  expect((await action({action:'wallet_budget',wallet,budget:null})).status).toBe(200);expect(f.issuer.walletBudget(wallet)).toBe(10000n);
  expect((await action({action:'note',kind:'coins',ref:coin,note:'Investigate'})).status).toBe(200);
  expect(db.get('SELECT note FROM admin_notes WHERE kind=? AND ref=?','coins',coin).note).toBe('Investigate');
  expect((await action({action:'note',kind:'coins',ref:coin,note:''})).status).toBe(200);
  expect(db.get('SELECT note FROM admin_notes WHERE kind=? AND ref=?','coins',coin)).toBeUndefined();
  expect((await action({action:'quarantine',coin})).status).toBe(200);expect(db.get('SELECT reason FROM quarantine WHERE coin=?',coin).reason).toBe('manual admin quarantine');
  const activeChallenge='ab'.repeat(32),expiredChallenge='cd'.repeat(32);
  db.run('INSERT INTO registration(challenge,spki,name,expires) VALUES(?,?,?,?)',activeChallenge,Buffer.alloc(1),'test',Math.floor(Date.now()/1000)+3600);
  db.run('INSERT INTO registration(challenge,spki,name,expires) VALUES(?,?,?,?)',expiredChallenge,Buffer.alloc(1),'test',0);
  expect((await action({action:'registration_delete',challenge:activeChallenge})).status).toBe(400);
  expect((await action({action:'registration_delete',challenge:expiredChallenge})).status).toBe(200);
  const data=await fetch(url+'/admin/api/data/summary',{headers:{cookie:sessionCookie}});expect(data.status).toBe(200);expect((await data.json()).issuancePaused).toBe(true);
  expect((await fetch(url+'/admin/api/logout',{method:'POST',headers:{cookie:sessionCookie,'x-csrf-token':csrf}})).status).toBe(200);
  expect((await fetch(url+'/admin/api/data/summary',{headers:{cookie:sessionCookie}})).status).toBe(401);
 }finally{await app.close();}
},30000);


test('demo reset requires opt-in, authenticated session, CSRF, explicit phrase and current password; wipes data and preserves monotonic trust',async()=>{
 const f=fixture();f.issuer.cfg.adminPassword='separate-test-password-123';const cfg=f.issuer.cfg;
 const module=await Test.createTestingModule({controllers:[AdminWebController],providers:[{provide:Issuer,useValue:f.issuer}]}).compile();const app=module.createNestApplication({bodyParser:false,logger:false});app.use(json({type:'application/json',limit:'16kb'}));
 try{await app.listen(0,'127.0.0.1');const url=await app.getUrl();const login=await fetch(url+'/admin/api/login',{method:'POST',headers:{'content-type':'application/json','x-unplugpay-admin':'1'},body:JSON.stringify({password:cfg.adminPassword})});const cookie=login.headers.get('set-cookie')!.split(';')[0],csrf=(await login.json()).csrf;const body={confirmation:'RESETUJ SYSTEM',password:cfg.adminPassword};
 const reset=(data:unknown=body,token=csrf,session=cookie)=>fetch(url+'/admin/api/reset',{method:'POST',headers:{cookie:session,'content-type':'application/json','x-csrf-token':token},body:JSON.stringify(data)});
 expect((await reset()).status).toBe(403);cfg.allowDemoReset=true;expect((await reset(body,csrf,'')).status).toBe(401);expect((await reset(body,'wrong')).status).toBe(403);expect((await reset({...body,confirmation:'wrong'})).status).toBe(400);expect((await reset({...body,password:'wrong'})).status).toBe(401);
 expect(db.get('SELECT COUNT(*) AS n FROM coins').n).toBeGreaterThan(0);
 const previous=db.get('SELECT MAX(version) AS n FROM trust').n,meta=db.all('SELECT * FROM meta ORDER BY k');
 const res=await reset();expect(res.status).toBe(200);expect((await res.json()).trustVersion).toBe(previous+1);
 for(const row of db.all("SELECT name FROM sqlite_schema WHERE type='table' AND name NOT LIKE 'sqlite_%'")){if(['meta','trust','outbox','policies'].includes(row.name))continue;expect(db.get('SELECT COUNT(*) AS n FROM '+row.name).n).toBe(0);}
 expect(db.all('SELECT * FROM meta ORDER BY k')).toEqual(meta);expect(db.get('SELECT COUNT(*) AS n FROM trust').n).toBe(1);expect(db.get('SELECT COUNT(*) AS n FROM outbox').n).toBe(1);expect(db.get('SELECT COUNT(*) AS n FROM policies').n).toBe(1);expect(f.issuer.modelVariants()).toEqual(cfg.attestation.models.map(m=>({...m,archived:false,revoked:false})));expect(f.issuer.issuancePaused()).toBe(false);expect(db.get('SELECT COUNT(*) AS n FROM nodes').n).toBe(0);
 }finally{await app.close();}
},30000);

 test('expired mint distinguishes unissued requests from committed exact retries',()=>{
 const f=fixture();
 db.run('UPDATE mint_requests SET expires=0 WHERE request=?',f.request.toString('hex'));
 expect(eq(f.issuer.mint(f.mintRequest),f.minted)).toBe(true);
 const request=nonce(),cb=rec(f.network,f.wid,request,f.amount);
 const challenge=at(f.issuer.mintChallenge(rec(cb,sign(f.wallet.privateKey,domain('OTC/MINT-CHALLENGE/v1',cb)),f.cert)),1);
 const original=fields(at(f.mintRequest,0),8);
 const body=rec(f.network,f.wid,request,f.amount,challenge,...original.slice(5));
 const pending=rec(body,sign(f.wallet.privateKey,domain('OTC/MINT-REQUEST/v1',body)));
 db.run('UPDATE mint_requests SET expires=0 WHERE request=?',request.toString('hex'));
 expect(()=>f.issuer.mint(pending)).toThrow(ExpiredMintChallenge);
 expect(()=>new IssuerController(f.issuer).mint(encode(pending))).toThrow('Mint challenge expired');
 expect(db.get('SELECT COUNT(*) AS n FROM coins').n).toBe(1);
},30000);

test('compatibility checks fresh policy without creating wallets and consumes challenges',()=>{
  const f=fixture(),before=db.get('SELECT COUNT(*) AS n FROM wallets').n;
  const w=kp(),p=spki(w.publicKey),name='device-compatibility';
  const probe=(brand='fixture',model='mock',wrong=false)=>{
   const ch=bin(at(f.issuer.registrationChallenge(rec(f.network,p,name)),0));
   const evidence=at(at(f.registrationRequest(w,name,ch,brand,model,wrong?nonce():ch),0),4);
   return rec(f.network,p,ch,[evidence]);
  };
  const yes=probe();expect(uint(at(f.issuer.deviceCompatibility(yes),0))).toBe(1n);
  expect(()=>f.issuer.deviceCompatibility(yes)).toThrow('Invalid compatibility challenge');
  expect(uint(at(f.issuer.deviceCompatibility(probe('unknown','unknown')),0))).toBe(0n);
  expect(uint(at(f.issuer.deviceCompatibility(probe('fixture','mock',true)),0))).toBe(0n);
  const c=bin(at(f.issuer.registrationChallenge(rec(f.network,p,name)),0));
  expect(uint(at(f.issuer.deviceCompatibility(rec(f.network,p,c,[])),0))).toBe(0n);
  expect(db.get('SELECT COUNT(*) AS n FROM wallets').n).toBe(before);
 });
test('qualified model registers and mints; replay does not add a wallet',()=>{
 const f=fixture();
 expect(db.get('SELECT COUNT(*) AS n FROM wallets').n).toBe(1);
 expect(db.get('SELECT COUNT(*) AS n FROM coins').n).toBe(1);
 const name='mock wallet',ch=bin(at(f.issuer.registrationChallenge(rec(f.network,spki(f.wallet.publicKey),name)),0));
 const req=f.registrationRequest(f.wallet,name,ch);
 expect(eq(at(f.issuer.register(req),0),f.cert)).toBe(true);
 expect(eq(at(f.issuer.register(req),0),f.cert)).toBe(true);
 expect(db.get('SELECT COUNT(*) AS n FROM wallets').n).toBe(1);
},30000);

test('registration rejects absent, unqualified, disabled, revoked and invalid challenge without creating wallets',()=>{
 const f=fixture();
 const reject=(code:string,brand:string,model:string,wrong=false)=>{
  const w=kp(),p=spki(w.publicKey),name='policy test',ch=bin(at(f.issuer.registrationChallenge(rec(f.network,p,name)),0));
  const req=f.registrationRequest(w,name,ch,brand,model,wrong?nonce():ch);
  expect(()=>f.issuer.register(req)).toThrow(code);
  expect(db.get('SELECT * FROM wallets WHERE id=?',walletId(p).toString('hex'))).toBeUndefined();
  expect(db.get('SELECT used FROM registration WHERE challenge=?',ch.toString('hex')).used).toBe(0);
 };
 reject('MODEL_NOT_LISTED','unknown','unknown');
 reject('MODEL_NOT_QUALIFIED','Xiaomi','24129PN74G');
 reject('ATTESTATION_INVALID','fixture','mock',true);
 db.run('INSERT INTO model_variants VALUES(?,?,?,?,1,0,0,0)','fixture','mock',1,'hardware');
 reject('NEW_KEYS_DISABLED','fixture','mock');
 db.run('UPDATE model_variants SET revoked=1 WHERE brand=? AND model=? AND profile=? AND usage=?','fixture','mock',1,'hardware');
 reject('MODEL_REVOKED','fixture','mock');
 const w=kp(),p=spki(w.publicKey),ch=bin(at(f.issuer.registrationChallenge(rec(f.network,p,'legacy')),0));
 expect(()=>f.issuer.register(rec(f.network,p,'legacy',ch,sign(w.privateKey,domain('OTC/REGISTER/v1',ch,p))))).toThrow('ATTESTATION_REQUIRED');
 expect(db.get('SELECT COUNT(*) AS n FROM wallets').n).toBe(1);
},30000);

test('all four registration and mint combinations use the exact signed 405 mode and profile',()=>{
 const f=fixture(),brand='selective',model='test';
 const set=(profile:number,usage:string,enabled:boolean)=>db.run('INSERT INTO model_variants(brand,model,profile,usage,qualified,new_keys,archived,revoked) VALUES(?,?,?,?,1,?,0,0)',brand,model,profile,usage,Number(enabled));
 set(1,'hardware',true);set(1,'software',false);set(2,'hardware',false);set(2,'software',false);
 db.tx(()=>f.issuer.publishTrust());
 const rules=arr(at(at(decode(f.issuer.trust()),0),6)).filter(x=>at(x,0)===brand);
 expect(rules).toHaveLength(4);
 expect(rules.filter(x=>uint(at(x,3))===1n)).toHaveLength(1);
 for(const profile of [1,2])for(const usage of ['hardware','software'] as const){
  const w=kp(),pk=spki(w.publicKey),name='selective probe',ch=bin(at(f.issuer.registrationChallenge(rec(f.network,pk,name)),0));
  const reg=f.registrationRequest(w,name,ch,brand,model,ch,usage,profile);
  const allowed=profile===1&&usage==='hardware';
  if(allowed)expect(f.issuer.walletCert(at(f.issuer.register(reg),0))).toBe(walletId(pk).toString('hex'));
  else{expect(()=>f.issuer.register(reg)).toThrow('NEW_KEYS_DISABLED');expect(db.get('SELECT id FROM wallets WHERE id=?',walletId(pk).toString('hex'))).toBeUndefined();}
  const rid=nonce(),amount=100n,cb=rec(f.network,f.wid,rid,amount);
  const mc=bin(at(f.issuer.mintChallenge(rec(cb,sign(f.wallet.privateKey,domain('OTC/MINT-CHALLENGE/v1',cb)),f.cert)),1));
  const evidence=at(at(f.registrationRequest(f.wallet,'mint probe',mc,brand,model,mc,usage,profile),0),4);
  const pub=bin(at(evidence,0),1,512),chain=arr(at(evidence,1)).map(x=>bin(x,1,32768)),hashes=chain.map(sha);
  const proof=rec(pub,hashes,mc),pid=id(names.proof,proof),bb=rec(1n,f.network,pub,pid,f.wid,mc);
  const tab=(v:[Buffer,Cbor][] = [])=>table(new Map(v.map(([k,x])=>[k.toString('hex'),x])));
  const fragment=rec(tab(),tab(),tab(),tab([[pid,proof]]),tab(chain.map((x,i)=>[hashes[i],x])),tab([[pid,rec(bb,sign(f.wallet.privateKey,domain('OTC/BIND/v1',bb)))]]),tab([[f.wid,f.cert]]),tab());
  const body=rec(f.network,f.wid,rid,amount,mc,rec(amount,pub,pid,f.wid),encode(fragment),f.cert);
  const mint=rec(body,sign(f.wallet.privateKey,domain('OTC/MINT-REQUEST/v1',body)));
  if(allowed)expect(bin(at(f.issuer.mint(mint),0))).toHaveLength(32);
  else expect(()=>f.issuer.mint(mint)).toThrow('NEW_KEYS_DISABLED');
 }
 expect(db.get('SELECT COUNT(*) AS n FROM wallets').n).toBe(2);
 expect(db.get('SELECT COUNT(*) AS n FROM coins').n).toBe(2);
},30000);

test('rejects a database with grouped device permissions without deleting financial records',()=>{
 const f=fixture(),previous=db.get('SELECT MAX(version) AS n FROM trust').n;
 db.sql.exec('CREATE TABLE managed_models(brand TEXT)');
 expect(()=>new LedgerDb(f.issuer.cfg)).toThrow('Old grouped device-policy database');
 expect(db.get('SELECT COUNT(*) AS n FROM coins').n).toBe(1);
 expect(db.get('SELECT MAX(version) AS n FROM trust').n).toBe(previous);
},30000);

test('historical coin reference blocks deletion independently of registration',()=>{
 const f=fixture(),m={brand:'coin-only',model:'fixture',profile:1,usageLimit:'hardware' as const};
 db.run('INSERT INTO model_variants VALUES(?,?,?,?,1,1,0,0)',m.brand,m.model,m.profile,m.usageLimit);
 expect(f.issuer.variantDeleteBlock(m)).toBeNull();
 // Isolate the ledger reference check from registration; existing coin rows are retained after spending.
 const original=db.get('SELECT hardware FROM coins WHERE id=?',f.cid.toString('hex'));
 db.run('UPDATE coins SET hardware=? WHERE id=?',JSON.stringify({...JSON.parse(original.hardware),...m}),f.cid.toString('hex'));
 expect(f.issuer.variantDeleteBlock(m)).toBe('COINS');
 expect(db.get('SELECT COUNT(*) AS n FROM variant_registrations WHERE brand=?',m.brand).n).toBe(0);
 expect(f.issuer.variantDeleteBlock({...m,usageLimit:'software'})).toBe('NOT_FOUND');
},30000);

test('PayU checkout permits exactly the two HTTPS sandbox origins',()=>{
 fixture(); // This suite's shared afterEach closes the per-test ledger.
 expect(sandboxCheckoutUrl('https://merch-prod.snd.payu.com/pay/?orderId=TEST')).toBe('https://merch-prod.snd.payu.com/pay/?orderId=TEST');
 expect(sandboxCheckoutUrl('https://secure.snd.payu.com/pay/')).toBe('https://secure.snd.payu.com/pay/');
 for(const url of ['https://merch-prod.payu.com/pay','http://merch-prod.snd.payu.com/pay','https://merch-prod.snd.payu.com.evil.test/pay','https://merch-prod.snd.payu.com:444/pay','https://attacker@merch-prod.snd.payu.com/pay'])expect(()=>sandboxCheckoutUrl(url)).toThrow();
});

test('PayU Sandbox checkout, verified completion and one-time mint are bound to exact wallet and amount',async()=>{
 const f=fixture(),cfg=f.issuer.cfg;
 cfg.payu={posId:'1234',clientId:'1234',clientSecret:'sandbox-test-secret',secondKey:'sandbox-test-second-key',publicBaseUrl:'https://example.test'};
 const topup=nonce(),external=topup.toString('hex'),orderId='PAYU_TEST_01',amount=1234n;
 let state='NEW',returnedAmount='1234',currency='PLN',pos='1234',returnedExternal=external,createCount=0,retrieveCount=0;
 const provider=async(input:RequestInfo|URL,init?:RequestInit)=>{
  const url=String(input);expect(url.startsWith('https://secure.snd.payu.com/')).toBe(true);expect(init?.redirect).toBe('manual');
  if(url.endsWith('/oauth/authorize')){
   expect(String(init?.body)).toContain('grant_type=client_credentials');
   return Response.json({access_token:'sandbox-token',expires_in:3600});
  }
  expect((init?.headers as Record<string,string>).Authorization).toBe('Bearer sandbox-token');
  if(init?.method==='POST'){
   createCount++;const body=JSON.parse(String(init.body));expect(body).toMatchObject({merchantPosId:'1234',extOrderId:external,currencyCode:'PLN',totalAmount:'1234',notifyUrl:'https://example.test/v1/topup/payu/notify'});
   return Response.json({status:{statusCode:'SUCCESS'},extOrderId:external,orderId,redirectUri:'https://merch-prod.snd.payu.com/pay/?orderId='+orderId},{status:302});
  }
  retrieveCount++;
  return Response.json({orders:[{orderId,extOrderId:returnedExternal,merchantPosId:pos,currencyCode:currency,totalAmount:returnedAmount,status:state}]});
 };
 const service=new PayuTopups(f.issuer,provider as typeof fetch);
 const signed=(body:Cbor,name:string,key=f.wallet.privateKey,cert=f.cert)=>rec(body,sign(key,domain(name,body)),cert);
 const create=rec(f.network,f.wid,topup,amount),status=rec(f.network,f.wid,topup);
 const creation=signed(create,'OTC/PAYU-CREATE/v1'),lookup=signed(status,'OTC/PAYU-STATUS/v1');
 const request=nonce(),body=rec(f.network,f.wid,request,amount,topup);
 const challenge=signed(body,'OTC/MINT-CHALLENGE/v1');
 const unpaid=rec(f.network,f.wid,nonce(),amount);
 expect(()=>f.issuer.mintChallenge(signed(unpaid,'OTC/MINT-CHALLENGE/v1'))).toThrow('PayU top-up required');
 await expect(service.create(signed(create,'OTC/PAYU-CREATE/v1',kp().privateKey),'127.0.0.1')).rejects.toThrow();
 expect(db.get('SELECT COUNT(*) AS n FROM payu_topups').n).toBe(0);
 const overLimit=rec(f.network,f.wid,nonce(),20001n);
 expect(at(await service.create(signed(overLimit,'OTC/PAYU-CREATE/v1'),'127.0.0.1'),2)).toBe('REJECTED');
 expect(db.get('SELECT COUNT(*) AS n FROM payu_topups').n).toBe(0);
 const started=await service.create(creation,'127.0.0.1');
 expect(at(started,2)).toBe('PENDING');expect(at(started,3)).toBe('https://merch-prod.snd.payu.com/pay/?orderId='+orderId);
 expect(at(await service.create(creation,'127.0.0.1'),2)).toBe('PENDING');expect(createCount).toBe(1);
 expect(()=>f.issuer.mintChallenge(challenge)).toThrow('Confirmed PayU top-up required');
 const raw=Buffer.from(JSON.stringify({order:{extOrderId:external,orderId,status:'COMPLETED'}}));
 const signature='sender=checkout;signature='+createHash('md5').update(raw).update(cfg.payu.secondKey).digest('hex')+';algorithm=MD5;content=DOCUMENT';
 expect(validNotification(raw,signature,cfg.payu.secondKey)).toBe(true);
 expect(validNotification(Buffer.concat([raw,Buffer.from(' ')]),signature,cfg.payu.secondKey)).toBe(false);
 await expect(service.notify(raw,'signature=00000000000000000000000000000000;algorithm=MD5;content=DOCUMENT')).rejects.toThrow();
 // A correctly signed callback alone cannot fund mint: provider still says pending.
 await service.notify(raw,signature);
 expect(db.get('SELECT state FROM payu_topups WHERE id=?',external).state).toBe('PENDING');
 state='COMPLETED';returnedAmount='1235';
 await expect(service.status(lookup)).rejects.toThrow();returnedAmount='1234';currency='EUR';
 await expect(service.status(lookup)).rejects.toThrow();currency='PLN';pos='9999';
 await expect(service.status(lookup)).rejects.toThrow();pos='1234';returnedExternal='f'.repeat(64);
 await expect(service.status(lookup)).rejects.toThrow();returnedExternal=external;
 expect(db.get('SELECT state FROM payu_topups WHERE id=?',external).state).toBe('PENDING');
 await service.notify(raw,signature);
 expect(at(await service.status(lookup),2)).toBe('COMPLETED');expect(retrieveCount).toBeGreaterThan(0);
 const wrongAmount=rec(f.network,f.wid,nonce(),amount+1n,topup);
 expect(()=>f.issuer.mintChallenge(signed(wrongAmount,'OTC/MINT-CHALLENGE/v1'))).toThrow('Confirmed PayU top-up required');
 // An expired unissued mint can be recovered with a new request using the same top-up.
 f.issuer.mintChallenge(challenge);
 db.run('UPDATE mint_requests SET expires=0 WHERE wallet=? AND request=?',f.wid.toString('hex'),request.toString('hex'));
 const rid=nonce(),newBody=rec(f.network,f.wid,rid,amount,topup);
 const mc=bin(at(f.issuer.mintChallenge(signed(newBody,'OTC/MINT-CHALLENGE/v1')),1));
 const otherRid=nonce(),otherBody=rec(f.network,f.wid,otherRid,amount,topup);
 f.issuer.mintChallenge(signed(otherBody,'OTC/MINT-CHALLENGE/v1'));
 const evidence=at(at(f.registrationRequest(f.wallet,'paid mint',mc),0),4);
 const pub=bin(at(evidence,0),1,512),chain=arr(at(evidence,1)).map(x=>bin(x,1,32768)),hashes=chain.map(sha);
 const proof=rec(pub,hashes,mc),pid=id(names.proof,proof),bb=rec(1n,f.network,pub,pid,f.wid,mc);
 const tab=(v:[Buffer,Cbor][] = [])=>table(new Map(v.map(([k,x])=>[k.toString('hex'),x])));
 const fragment=rec(tab(),tab(),tab(),tab([[pid,proof]]),tab(chain.map((x,i)=>[hashes[i],x])),tab([[pid,rec(bb,sign(f.wallet.privateKey,domain('OTC/BIND/v1',bb)))]]),tab([[f.wid,f.cert]]),tab());
 const mintBody=rec(f.network,f.wid,rid,amount,mc,rec(amount,pub,pid,f.wid),encode(fragment),f.cert);
 const mint=rec(mintBody,sign(f.wallet.privateKey,domain('OTC/MINT-REQUEST/v1',mintBody)));
 const minted=f.issuer.mint(mint);
 expect(bin(at(minted,0))).toHaveLength(32);expect(eq(f.issuer.mint(mint),minted)).toBe(true);
 expect(at(await service.status(lookup),2)).toBe('CONSUMED');
 await service.notify(raw,signature);expect(db.get('SELECT state FROM payu_topups WHERE id=?',external).state).toBe('CONSUMED');
 expect(()=>f.issuer.mintChallenge(signed(rec(f.network,f.wid,nonce(),amount,topup),'OTC/MINT-CHALLENGE/v1'))).toThrow('Confirmed PayU top-up required');
 expect(db.get('SELECT COUNT(*) AS n FROM coins').n).toBe(2);
 expect(db.get('SELECT consumed_request FROM payu_topups WHERE id=?',external).consumed_request).toBe(rid.toString('hex'));
},30000);

test('TEST issuance fails closed if PayU is not configured',()=>{
 const f=fixture();f.issuer.cfg.attestation.mock=false;
 const body=rec(f.network,f.wid,nonce(),100n);
 expect(()=>f.issuer.mintChallenge(rec(body,sign(f.wallet.privateKey,domain('OTC/MINT-CHALLENGE/v1',body)),f.cert))).toThrow('PayU top-up required');
 // A previously committed exact request can still be returned; it cannot mint again.
 expect(eq(f.issuer.mint(f.mintRequest),f.minted)).toBe(true);
},30000);
