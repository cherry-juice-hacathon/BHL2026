import { TextDecoder } from 'node:util';
export type Key = bigint | Buffer;
export type Cbor = bigint | Buffer | string | Cbor[] | Map<Key,Cbor>;
export const MAX = (1n<<64n)-1n;
export function check(v:unknown,msg='Invalid protocol data'): asserts v { if(!v) throw new Error(msg); }
export const rec=(...fields:Cbor[])=>new Map<Key,Cbor>(fields.map((v,i)=>[BigInt(i),v]));
export function map(v:Cbor):Map<Key,Cbor>{check(v instanceof Map);return v;}
export function at(v:Cbor,i:number):Cbor {const x=map(v).get(BigInt(i));check(x!==undefined);return x;}
export function fields(v:Cbor,n:number):Cbor[]{check(map(v).size===n);return Array.from({length:n},(_,i)=>at(v,i));}
export function uint(v:Cbor,positive=false):bigint{check(typeof v==='bigint'&&v>=0n&&v<=MAX&&(!positive||v>0n));return v;}
export function bin(v:Cbor,min=32,max=min):Buffer{check(Buffer.isBuffer(v)&&v.length>=min&&v.length<=max);return v;}
export function arr(v:Cbor,min=0,max=4096):Cbor[]{check(Array.isArray(v)&&v.length>=min&&v.length<=max);return v;}
export function str(v:Cbor,max=256):string{check(typeof v==='string'&&Buffer.byteLength(v)>0&&Buffer.byteLength(v)<=max);return v;}
export function sum(v:bigint[]):bigint {return uint(v.reduce((a,b)=>a+b,0n));}
export const eq=(a:Cbor,b:Cbor)=>encode(a).equals(encode(b));
export const hex=(v:Cbor)=>bin(v).toString('hex');
const key=(v:Cbor):Key=>{check(typeof v==='bigint'||Buffer.isBuffer(v)&&v.length===32);return v;};
const utf=new TextDecoder('utf-8',{fatal:true,ignoreBOM:true});
export function encode(v:Cbor,limit=1048576):Buffer{
 const parts:Buffer[]=[];let size=0,items=0;
 const put=(b:Buffer)=>{size+=b.length;check(size<=limit,'CBOR size');parts.push(b);};
 function head(m:number,n:bigint){uint(n);if(n<24n){put(Buffer.from([m*32+Number(n)]));return;}
 const w=n<=255n?1:n<=65535n?2:n<=4294967295n?4:8;const b=Buffer.alloc(w+1);b[0]=m*32+({1:24,2:25,4:26,8:27}[w]!);let x=n;for(let i=w;i>0;i--){b[i]=Number(x&255n);x>>=8n;}put(b);}
 function item(x:Cbor,d:number){check(d<=24&&++items<=32768,'CBOR complexity');
 if(typeof x==='bigint')head(0,x);
 else if(Buffer.isBuffer(x)){head(2,BigInt(x.length));put(x);}
 else if(typeof x==='string'){const b=Buffer.from(x);check(utf.decode(b)===x);head(3,BigInt(b.length));put(b);}
 else if(Array.isArray(x)){head(4,BigInt(x.length));for(const y of x)item(y,d+1);}
 else {check(x instanceof Map);const keys=[...x.keys()].map(k=>({k,b:encode(key(k),64)})).sort((a,b)=>Buffer.compare(a.b,b.b));head(5,BigInt(keys.length));let prev:Buffer|undefined;for(const {k,b} of keys){check(!prev||Buffer.compare(prev,b)<0);prev=b;item(k,d+1);item(x.get(k)!,d+1);}}
 }item(v,0);return Buffer.concat(parts,size);
}
export function decode(data:Buffer,limit=1048576):Cbor{
 check(Buffer.isBuffer(data)&&data.length>0&&data.length<=limit);let p=0,items=0;
 const byte=()=>{check(p<data.length);return data[p++];};
 function argument(a:number){if(a<24)return BigInt(a);check(a>=24&&a<=27);const w=2**(a-24);let n=0n;for(let i=0;i<w;i++)n=n*256n+BigInt(byte());check(n>=[24n,256n,65536n,4294967296n][a-24]);return n;}
 function length(n:bigint,max:number){check(n<=BigInt(Math.max(0,max)));return Number(n);}
 function item(d:number):Cbor{check(d<=24&&++items<=32768);const h=byte(),m=h>>5,n=argument(h&31);
 if(m===0)return n;
 if(m===2||m===3){const l=length(n,data.length-p);const b=Buffer.from(data.subarray(p,p+l));p+=l;return m===2?b:utf.decode(b);}
 if(m===4){const l=length(n,Math.min(data.length-p,32768-items));return Array.from({length:l},()=>item(d+1));}
 check(m===5);const l=length(n,Math.min((data.length-p)>>1,(32768-items)>>1));const r=new Map<Key,Cbor>();let prev:Buffer|undefined;
 for(let i=0;i<l;i++){const start=p,k=key(item(d+1)),b=data.subarray(start,p);check(!prev||Buffer.compare(prev,b)<0);prev=b;r.set(k,item(d+1));}return r;
 }const v=item(0);check(p===data.length&&encode(v,limit).equals(data));return v;
}
export function dict(v:Cbor):Map<string,Cbor>{const result=new Map<string,Cbor>();for(const [k,x] of map(v)){const id=hex(k);check(!result.has(id));result.set(id,x);}check(result.size<=4096);return result;}
export function table(v:Map<string,Cbor>):Map<Key,Cbor>{return new Map([...v].map(([k,x])=>[Buffer.from(k,'hex'),x]));}
