import {Cbor,arr,bin,check,dict,fields,str,sum,uint} from './cbor';
type T='proof'|'output'|'mintBody'|'mint'|'wallet'|'offerBody'|'offer'|'bindingBody'|'binding'|'txBody'|'tx'|'witness'|'bundle'|'policy'|'signedPolicy'|'model'|'revokedModel'|'trustBody'|'trust'|'redeemBody'|'refreshBody'|'redeem'|'refresh'|'reportBody'|'report';
export function validate(t:T,v:Cbor):Cbor{
 const f=(n:number)=>fields(v,n),u=(x:Cbor)=>uint(x,true),id=(x:Cbor)=>bin(x),spki=(x:Cbor)=>bin(x,1,512),sig=(x:Cbor)=>bin(x,8,72);
 const ver=(a:Cbor[])=>{check(uint(a[0])===1n);id(a[1]);};
 const signed=(type:T)=>{const a=f(2);validate(type,a[0]);sig(a[1]);};
 const list=(type:T,x:Cbor,min=0,max=4096)=>arr(x,min,max).forEach(y=>validate(type,y));
 switch(t){
 case 'proof':{const a=f(3);spki(a[0]);const h=arr(a[1],1,32).map(x=>id(x).toString('hex'));check(new Set(h).size===h.length);id(a[2]);break;}
 case 'output':{const a=f(4);u(a[0]);spki(a[1]);id(a[2]);id(a[3]);break;}
 case 'mintBody':{const a=f(9);ver(a);check(a[2]==='OTC-TEST');id(a[3]);id(a[4]);const k=uint(a[5]);check(k===1n||k===2n);check(id(a[6]).equals(Buffer.alloc(32))===(k===1n));id(a[7]);list('output',a[8],1,k===2n?1:4096);sum(arr(a[8]).map(x=>u(fields(x,4)[0])));break;}
 case 'mint':signed('mintBody');break;
 case 'wallet':{const a=f(6);ver(a);spki(a[2]);check([1n,2n].includes(uint(a[3])));str(a[4]);sig(a[5]);break;}
 case 'offerBody':{const a=f(8);ver(a);id(a[2]);u(a[3]);id(a[4]);spki(a[5]);id(a[6]);id(a[7]);break;}
 case 'offer':{const a=f(3);validate('offerBody',a[0]);validate('wallet',a[1]);sig(a[2]);break;}
 case 'bindingBody':{const a=f(6);ver(a);spki(a[2]);a.slice(3).forEach(id);break;}
 case 'binding':signed('bindingBody');break;
 case 'txBody':{const a=f(8);ver(a);check(a[2]==='OTC-TEST');a.slice(3,6).forEach(id);const ins=arr(a[6],1,1024).map(id);check(ins.every((x,i)=>i===0||Buffer.compare(ins[i-1],x)<0));list('output',a[7],1,2);sum(arr(a[7]).map(x=>u(fields(x,4)[0])));break;}
 case 'witness':{const a=f(2);id(a[0]);sig(a[1]);break;}
 case 'tx':{const a=f(2);validate('txBody',a[0]);list('witness',a[1],1,1024);const ins=arr(fields(a[0],8)[6]).map(x=>id(x).toString('hex'));const ws=arr(a[1]).map(x=>id(fields(x,2)[0]).toString('hex'));check(ws.length===ins.length&&new Set(ws).size===ins.length&&ws.every(x=>ins.includes(x)));break;}
 case 'bundle':{const a=f(8);const types: (T|null)[]=['mint','tx','offer','proof',null,'binding','wallet','signedPolicy'];let nodes=0;a.forEach((x,i)=>{const m=dict(x);if(i<2)nodes+=m.size;for(const y of m.values())if(types[i])validate(types[i]!,y);else bin(y,1,32768);});check(nodes<=4096);break;}
 case 'policy':{const a=f(10);a.slice(0,9).forEach(u);uint(a[9]);break;}
 case 'signedPolicy':signed('policy');break;
 case 'model':{const a=f(v instanceof Map&&v.size===6?6:4);str(a[0]);str(a[1]);const p=arr(a[2],1,2).map(x=>uint(x));check(p.every(x=>x===1n||x===2n)&&new Set(p).size===p.length);check([0n,1n].includes(uint(a[3])));if(a.length===6){check(p.length===1&&[1n,2n].includes(uint(a[4]))&&[0n,1n].includes(uint(a[5])));}break;}
 case 'revokedModel':{const a=f(v instanceof Map&&v.size===4?4:3);str(a[0]);str(a[1]);check([1n,2n].includes(uint(a[2])));if(a.length===4)check([1n,2n].includes(uint(a[3])));break;}
 case 'trustBody':{const a=f(11);u(a[0]);id(a[1]);u(a[2]);arr(a[3],1).forEach(spki);arr(a[4],1).forEach(x=>bin(x,1,32768));validate('signedPolicy',a[5]);list('model',a[6]);arr(a[7]).forEach(x=>bin(x,1,32));list('revokedModel',a[8]);arr(a[9]).forEach(id);arr(a[10]).forEach(id);break;}
 case 'trust':signed('trustBody');break;
 case 'redeemBody':{const a=f(5);ver(a);a.slice(2).forEach(id);break;}
 case 'refreshBody':{const a=f(7);ver(a);id(a[2]);spki(a[3]);validate('proof',a[4]);validate('binding',a[5]);id(a[6]);break;}
 case 'redeem':signed('redeemBody');break;
 case 'refresh':signed('refreshBody');break;
 case 'reportBody':{const a=f(7);ver(a);validate('wallet',a[2]);validate('bundle',a[3]);/* Individual requests validated independently by settlement. */arr(a[4]);arr(a[5]);uint(a[6]);break;}
 case 'report':signed('reportBody');break;
 }return v;
}
