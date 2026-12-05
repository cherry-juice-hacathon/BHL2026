import {createHash,createPublicKey,KeyObject,randomBytes,sign as nodeSign,verify as nodeVerify} from 'node:crypto';
import {Cbor,bin,check,encode} from './cbor';
export const sha=(b:Buffer)=>createHash('sha256').update(b).digest();
export const nonce=()=>randomBytes(32);
export const domain=(name:string,...v:Cbor[])=>encode([name,...v]);
export const id=(name:string,...v:Cbor[])=>sha(domain(name,...v));
export const walletId=(spki:Buffer)=>id('OTC/WALLET/v1',spki);
export const coinId=(origin:Buffer,i:number)=>id('OTC/OUT/v1',origin,BigInt(i));
export const names={mint:'OTC/MINT/v1',tx:'OTC/TX/v1',offer:'OTC/OFFER/v1',proof:'OTC/ATTEST/v1',policy:'OTC/POLICY/v1',trust:'OTC/TRUST/v1',redeem:'OTC/REDEEM-ID/v1',refresh:'OTC/REFRESH-ID/v1'} as const;
export function pub(spki:Buffer):KeyObject{bin(spki,1,512);const k=createPublicKey({key:spki,format:'der',type:'spki'});check(k.asymmetricKeyType==='ec'&&k.asymmetricKeyDetails?.namedCurve==='prime256v1'&&(k.export({format:'der',type:'spki'}) as Buffer).equals(spki),'Invalid P-256 SPKI');return k;}
const N=BigInt('0xffffffff00000000ffffffffffffffffbce6faada7179e84f3b9cac2fc632551');
function parse(sig:Buffer):[bigint,bigint]{bin(sig,8,72);check(sig[0]===48&&sig[1]===sig.length-2);let p=2;
 function n(){check(sig[p++]===2);const l=sig[p++];check(l>=1&&l<=33&&p+l<=sig.length);const b=sig.subarray(p,p+l);p+=l;check(!(b[0]&128)&&!(l>1&&b[0]===0&&!(b[1]&128)));const x=BigInt('0x'+b.toString('hex'));check(x>0n&&x<N);return x;}
 const a=n(),b=n();check(p===sig.length);return [a,b];}
function der(a:bigint,b:bigint){const part=(n:bigint)=>{let h=n.toString(16);if(h.length%2)h='0'+h;let x=Buffer.from(h,'hex');if(x[0]&128)x=Buffer.concat([Buffer.from([0]),x]);return Buffer.concat([Buffer.from([2,x.length]),x]);};const x=Buffer.concat([part(a),part(b)]);return Buffer.concat([Buffer.from([48,x.length]),x]);}
export function sign(k:KeyObject,msg:Buffer):Buffer{const [r,s]=parse(nodeSign('sha256',msg,k));return der(r,s>N/2n?N-s:s);}
export function verify(spki:Buffer,msg:Buffer,sig:Buffer):void{const [,s]=parse(sig);check(s<=N/2n&&nodeVerify('sha256',msg,pub(spki),sig),'Invalid signature');}
