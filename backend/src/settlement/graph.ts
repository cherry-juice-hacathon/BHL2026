import {Cbor,arr,at,bin,check,decode,dict,eq,fields,hex,sum,uint} from '../protocol/cbor';
import {coinId,domain,id,names,sha,verify} from '../protocol/crypto';
import {validate} from '../protocol/schema';
import {Issuer,bytes} from '../issuer/issuer';
import {Hardware} from '../issuer/attestation';
export interface Coin {id:string;origin:string;output:Cbor;hardware:Hardware}
export interface Node {id:string;kind:'MINT'|'TX';value:Cbor;inputs:string[];outputs:Coin[]}
export function verifyGraph(issuer:Issuer,bundle:Cbor){
 validate('bundle',bundle);const [mints,txs,offers,proofs,certs,bindings,wallets,policies]=fields(bundle,8).map(dict);
 const pol=new Map<string,Cbor>();
 for(const [k,v] of policies){const b=at(v,0),h=id(names.policy,b);check(h.toString('hex')===k);verify(issuer.cfg.spki,domain('OTC/POLICY-SIGN/v1',h),bin(at(v,1),8,72));pol.set(k,b);}
 for(const [k,v] of proofs)check(id(names.proof,v).toString('hex')===k);
 for(const [k,v] of certs)check(sha(bin(v,1,32768)).toString('hex')===k);
 for(const [k,v] of bindings)check(hex(at(at(v,0),3))===k);
 for(const [k,v] of wallets)check(issuer.walletCert(v)===k);
 for(const [k,v] of offers)check(id(names.offer,at(v,0)).toString('hex')===k);
 const nodes=new Map<string,Node>(),coins=new Map<string,Coin>();
 function add(k:string,v:Cbor,kind:'MINT'|'TX'){
  const b=at(v,0),h=id(kind==='MINT'?names.mint:names.tx,b);check(h.toString('hex')===k&&bin(at(b,1)).equals(issuer.network)&&!nodes.has(k));
  const p=pol.get(hex(at(b,kind==='MINT'?7:5)));check(p,'Missing signed historical policy');
  if(kind==='MINT'){check(bin(at(b,3)).equals(sha(issuer.cfg.spki)));verify(issuer.cfg.spki,domain('OTC/MINT-SIGN/v1',h),bin(at(v,1),8,72));
   const stored=issuer.db.get('SELECT body,kind FROM nodes WHERE id=?',k);
   check(stored&&stored.kind==='MINT'&&eq(at(v,0),at(decode(bytes(stored.body)),0)),'Unknown issuer mint');}
  const outputs=arr(at(b,kind==='MINT'?8:7)).map((out,index)=>{
   const cid=coinId(h,index).toString('hex');check(!coins.has(cid));const hw=issuer.output(out,bundle,false);
   const proof=proofs.get(hex(at(out,2)))!;check(BigInt(arr(at(proof,1)).length)<=uint(at(p,6)));
   const c={id:cid,origin:k,output:out,hardware:hw};coins.set(cid,c);return c;});
  const inputs=kind==='TX'?arr(at(b,6)).map(hex):[];
  if(kind==='MINT'&&uint(at(b,5))===1n)check(outputs.every(o=>uint(at(o.output,0))<=uint(at(p,1))));
  if(kind==='TX')check(BigInt(inputs.length)<=uint(at(p,2)));
  nodes.set(k,{id:k,value:v,kind,inputs,outputs});
 }
 for(const [k,v] of mints)add(k,v,'MINT');for(const [k,v] of txs)add(k,v,'TX');
 // Conflicting branches are evidence, not a reason to discard a valid signed spend.
 const done=new Set<string>(),ordered:Node[]=[];
 while(done.size<nodes.size){let progress=false;
 for(const n of nodes.values()){if(done.has(n.id)||!n.inputs.every(x=>{const c=coins.get(x);return c&&done.has(c.origin);}))continue;
  if(n.kind==='TX'){
   const body=at(n.value,0),ins=n.inputs.map(x=>coins.get(x)!),owner=hex(at(ins[0].output,3));
   check(ins.every(c=>hex(at(c.output,3))===owner));check(sum(ins.map(c=>uint(at(c.output,0))))===sum(n.outputs.map(c=>uint(at(c.output,0)))));
   const p=pol.get(hex(at(body,5)))!,cap=ins.reduce((m,c)=>uint(at(c.output,0))>m?uint(at(c.output,0)):m,uint(at(p,1)));
   check(n.outputs.every(c=>uint(at(c.output,0))<=cap));
   const offer=offers.get(hex(at(body,3)));check(offer);const ob=at(offer,0),cert=at(offer,1),receiver=issuer.walletCert(cert);
   check(bin(at(ob,1)).equals(issuer.network)&&hex(at(ob,7))===receiver);
   verify(bin(at(cert,2),1,512),domain('OTC/OFFER-SIGN/v1',bin(at(body,3))),bin(at(offer,2),8,72));
   const o=n.outputs[0].output;check(eq(at(o,0),at(ob,3))&&eq(at(o,1),at(ob,5))&&eq(at(o,2),at(ob,6))&&hex(at(o,3))===receiver);
   if(n.outputs.length===2)check(hex(at(n.outputs[1].output,3))===owner);
   const witnesses=new Map(arr(at(n.value,1)).map(w=>[hex(at(w,0)),bin(at(w,1),8,72)]));
   for(const c of ins)verify(bin(at(c.output,1),1,512),domain('OTC/SPEND/v1',Buffer.from(n.id,'hex'),Buffer.from(c.id,'hex')),witnesses.get(c.id)!);
  }
  done.add(n.id);ordered.push(n);progress=true;
 }check(progress,'Missing ancestry or cyclic graph');}
 return {nodes:ordered,coins};
}
