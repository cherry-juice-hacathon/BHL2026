import {check} from '../protocol/cbor';
export interface Der {cls:number;tag:number;constructed:boolean;data:Buffer;children:Der[]}
export function der(b:Buffer):Der{
 let p=0,count=0;
 function read(end:number,depth:number):Der{
 check(depth<32&&++count<4096&&p<end,'DER limit');const h=b[p++];let tag=h&31;
 if(tag===31){tag=0;let n=0,x:number;do{check(p<end&&++n<=4);x=b[p++];check(n!==1||x!==128);tag=tag*128+(x&127);}while(x&128);check(tag>=31);}
 check(p<end);let l=b[p++];if(l&128){const n=l&127;check(n>0&&n<=4&&p+n<=end&&b[p]!==0);l=0;for(let i=0;i<n;i++)l=l*256+b[p++];check(l>=128);}
 check(l<=end-p);const stop=p+l,data=b.subarray(p,stop),children:Der[]=[];
 if(h&32){while(p<stop)children.push(read(stop,depth+1));}else p=stop;
 return {cls:h>>6,tag,constructed:!!(h&32),data,children};
 }const n=read(b.length,0);check(p===b.length);return n;
}
export function expect(n:Der,tag:number,constructed=false):Der{check(n.cls===0&&n.tag===tag&&n.constructed===constructed);return n;}
export function integer(n:Der,tag=2):bigint{const b=expect(n,tag).data;check(b.length>0&&!(b[0]&128)&&!(b.length>1&&b[0]===0&&!(b[1]&128)));return BigInt('0x'+b.toString('hex'));}
export function oid(n:Der):string{const b=expect(n,6).data;check(b.length>0);const a:number[]=[];let x=0,open=false;for(const v of b){check(open||v!==128);x=x*128+(v&127);check(Number.isSafeInteger(x));open=!!(v&128);if(!open){a.push(x);x=0;}}check(!open&&a.length>0);const first=a.shift()!;const k=Math.min(2,Math.floor(first/40));return [k,first-40*k,...a].join('.');}
export function extensions(cert:Buffer){const root=expect(der(cert),16,true);check(root.children.length===3);const tbs=expect(root.children[0],16,true);const ext=tbs.children.filter(x=>x.cls===2&&x.tag===3);check(ext.length<=1);const result=new Map<string,{critical:boolean;value:Buffer}>();
 if(ext.length){check(ext[0].children.length===1);for(const n of expect(ext[0].children[0],16,true).children){const a=expect(n,16,true).children;check(a.length===2||a.length===3);const id=oid(a[0]);check(!result.has(id));let critical=false;if(a.length===3){const v=expect(a[1],1).data;check(v.length===1&&v[0]===255);critical=true;}result.set(id,{critical,value:expect(a[a.length-1],4).data});}}return result;}
