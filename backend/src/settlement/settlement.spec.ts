import {generateKeyPairSync,KeyObject} from 'node:crypto';
import {mkdtempSync,readFileSync,rmSync,writeFileSync} from 'node:fs';
import {tmpdir} from 'node:os';
import {join} from 'node:path';
import {execFileSync} from 'node:child_process';
import {Cbor,at,bin,decode,encode,eq,rec,table,uint} from '../protocol/cbor';
import {domain,id,names,nonce,sha,sign,walletId,verify} from '../protocol/crypto';
import {Config} from '../issuer/config';
import {LedgerDb} from '../issuer/db';
import {Issuer} from '../issuer/issuer';
import {Settlement} from './settlement';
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
function fixture(){
 dir=mkdtempSync(join(tmpdir(),'otc-mock-'));const issuerKey=kp();const pin=spki(issuerKey.publicKey);
 const network=id('OTC/MOCK-NETWORK/v1',pin);
 const openssl=(...args:string[])=>execFileSync('openssl',args,{cwd:dir,stdio:'ignore'});
 openssl('req','-x509','-newkey','ec','-pkeyopt','ec_paramgen_curve:prime256v1','-nodes','-keyout','root.key','-out','root.pem','-days','2','-subj','/CN=OTC MOCK ONLY','-addext','basicConstraints=critical,CA:TRUE,pathlen:0','-addext','keyUsage=critical,keyCertSign');
 openssl('x509','-in','root.pem','-outform','DER','-out','root.der');const root=readFileSync(join(dir,'root.der'));
 const cfg:Config={network,key:issuerKey.privateKey,spki:pin,database:join(dir,'ledger.sqlite'),adminToken:'mock-only-token-not-for-production',issueBudget:50000n,
 policy:rec(1n,20000n,8n,50000n,262144n,128n,8n,604800n,65536n,86400n),
 attestation:{roots:[root],models:[{brand:'fixture',model:'mock',profile:1,newKeys:true,qualified:false}],minPatch:202601,allowExperimental:true,skewSeconds:0,mock:true}};
 db=new LedgerDb(cfg);const issuer=new Issuer(cfg,db),settlement=new Settlement(issuer),wallet=kp(),wp=spki(wallet.publicKey),wid=walletId(wp);
 const reg=issuer.registrationChallenge(rec(network,wp,'mock wallet'));const c=bin(at(reg,0));
 const response=issuer.register(rec(network,wp,'mock wallet',c,sign(wallet.privateKey,domain('OTC/REGISTER/v1',c,wp))));
 const cert=at(response,0),request=nonce(),amount=10000n;
 const cb=rec(network,wid,request,amount),challenge=bin(at(issuer.mintChallenge(rec(cb,sign(wallet.privateKey,domain('OTC/MINT-CHALLENGE/v1',cb)),cert)),1));
 const coin=kp(),cp=spki(coin.publicKey);
 writeFileSync(join(dir,'coin.key'),coin.privateKey.export({format:'pem',type:'pkcs8'}));
 openssl('req','-new','-key','coin.key','-out','coin.csr','-subj','/CN=MOCK coin');
 const boot=seq(oct(Buffer.alloc(32)),Buffer.from([1,1,255]),enum0,oct(Buffer.alloc(32)));
 const hw=seq(tag(1,set(2)),tag(2,integer(3)),tag(3,integer(256)),tag(5,set(4)),tag(10,integer(1)),tag(405,integer(1)),tag(702,integer(0)),tag(704,boot),tag(706,integer(202601)),tag(710,oct(Buffer.from('fixture'))),tag(717,oct(Buffer.from('mock'))));
 const description=seq(integer(300),enum1,integer(300),enum1,oct(challenge),oct(Buffer.alloc(0)),seq(),hw);
 writeFileSync(join(dir,'ext.cnf'),'basicConstraints=critical,CA:FALSE\nkeyUsage=critical,digitalSignature\n1.3.6.1.4.1.11129.2.1.17=DER:'+description.toString('hex')+'\n');
 openssl('x509','-req','-in','coin.csr','-CA','root.pem','-CAkey','root.key','-set_serial','2','-days','2','-extfile','ext.cnf','-outform','DER','-out','coin.der');
 const leaf=readFileSync(join(dir,'coin.der')),proof=rec(cp,[sha(leaf),sha(root)],challenge),pid=id(names.proof,proof),bindingBody=rec(1n,network,cp,pid,wid,challenge),binding=rec(bindingBody,sign(wallet.privateKey,domain('OTC/BIND/v1',bindingBody))),out=rec(amount,cp,pid,wid);
 const tab=(entries:[Buffer,Cbor][]=[])=>table(new Map(entries.map(([k,v])=>[k.toString('hex'),v])));
 const fragment=rec(tab(),tab(),tab(),tab([[pid,proof]]),tab([[sha(leaf),leaf],[sha(root),root]]),tab([[pid,binding]]),tab([[wid,cert]]),tab());
 const mb=rec(network,wid,request,amount,challenge,out,encode(fragment),cert),mintRequest=rec(mb,sign(wallet.privateKey,domain('OTC/MINT-REQUEST/v1',mb)));
 const minted=issuer.mint(mintRequest),cid=bin(at(minted,0)),bundle=decode(bin(at(minted,1),1,1048576));
 expect(eq(issuer.mint(mintRequest),minted)).toBe(true);
 const redeem=()=>{const body=rec(1n,network,cid,wid,nonce()),rid=id(names.redeem,body);return rec(body,sign(coin.privateKey,domain('OTC/REDEEM/v1',rid,cid)));};
 const report=(requests:Cbor[])=>{const body=rec(1n,network,cert,bundle,requests,[],1n);const raw=encode(rec(body,sign(wallet.privateKey,domain('OTC/SETTLEMENT/v1',sha(encode(body))))));const h=sha(raw);for(let i=0,n=Math.ceil(raw.length/32768);i<n;i++)settlement.chunk(rec(h,BigInt(i),BigInt(n),raw.subarray(i*32768,(i+1)*32768)));const q=rec(1n,network,wid,h);return rec(q,sign(wallet.privateKey,domain('OTC/SETTLEMENT-QUERY/v1',q)),cert);};
 return {issuer,settlement,redeem,report,cid,wid,pin};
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
