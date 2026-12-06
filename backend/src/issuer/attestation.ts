import {X509Certificate} from 'node:crypto';
import {Cbor,arr,at,bin,check,dict,str,uint} from '../protocol/cbor';
import {id,names,pub,sha} from '../protocol/crypto';
import {Der,der,expect,extensions,integer,oid} from './der';
export type UsageMode='hardware'|'software';
export interface ModelRule{brand:string;model:string;profile:number;newKeys:boolean;qualified:boolean;revoked?:boolean;usageLimit:UsageMode}
export interface AttestationConfig{roots:Buffer[];models:ModelRule[];minPatch:number;allowExperimental:boolean;skewSeconds:number;mock:boolean}
export interface AttestedVariant{brand:string;model:string;profile:number;usageLimit:UsageMode}
export interface Hardware{brand:string;model:string;profile:number;serials:string[];experimental:boolean;usageLimit:UsageMode}
export type AttestationPolicyCode='MODEL_NOT_LISTED'|'MODEL_NOT_QUALIFIED'|'NEW_KEYS_DISABLED'|'MODEL_REVOKED'|'CERTIFICATE_REVOKED'|'ATTESTATION_INVALID'|'ATTESTATION_REQUIRED';
export class IssuerAttestationError extends Error {
 constructor(readonly code:AttestationPolicyCode){super(code);}
}
const OID='1.3.6.1.4.1.11129.2.1.17';
const allowedCritical=new Set(['2.5.29.15','2.5.29.19','2.5.29.14','2.5.29.35']);
const constraints=new Set(['2.5.29.30','2.5.29.33','2.5.29.36','2.5.29.54']);
const sigs=new Set(['1.2.840.10045.4.3.2','1.2.840.10045.4.3.3','1.2.840.10045.4.3.4','1.2.840.113549.1.1.11','1.2.840.113549.1.1.12','1.2.840.113549.1.1.13']);
function tags(n:Der){const m=new Map<number,Der>();for(const t of expect(n,16,true).children){check(t.cls===2&&t.constructed&&t.children.length===1&&!m.has(t.tag));m.set(t.tag,t.children[0]);}return m;}
export function attest(proof:Cbor,certs:Map<string,Cbor>,challenge:Buffer,cfg:AttestationConfig,fresh:boolean,observe?:(variant:AttestedVariant)=>void):Hardware{
 const spki=bin(at(proof,0),1,512);pub(spki);check(bin(at(proof,2)).equals(challenge));
 const hashes=arr(at(proof,1),1,32).map(x=>bin(x));
 const raw=hashes.map(h=>{const b=bin(certs.get(h.toString('hex'))!,1,32768);check(sha(b).equals(h));return b;});
 check(raw.length>=2&&new Set(hashes.map(x=>x.toString('hex'))).size===raw.length);
 const chain=raw.map(x=>{const c=new X509Certificate(x);check(c.raw.equals(x));return c;});
 check(cfg.roots.some(x=>x.equals(raw[raw.length-1])),'Unpinned root');
 const ex=raw.map(extensions);
 check(ex[0].has(OID)&&ex.slice(1).every(x=>!x.has(OID))&&!chain[0].ca);
 check((chain[0].publicKey.export({format:'der',type:'spki'}) as Buffer).equals(spki));
 let low=0,high=Number.MAX_SAFE_INTEGER;
 chain.forEach((c,i)=>{
  const alg=expect(der(raw[i]),16,true).children[1];check(sigs.has(oid(expect(alg,16,true).children[0])));
  const key=c.publicKey;check(key.asymmetricKeyType==='ec'&&['prime256v1','secp384r1','secp521r1'].includes(key.asymmetricKeyDetails?.namedCurve??'')||key.asymmetricKeyType==='rsa'&&(key.asymmetricKeyDetails?.modulusLength??0)>=2048);
  for(const [k,v] of ex[i])check(!constraints.has(k)&&(!v.critical||allowedCritical.has(k)));
  const bc=ex[i].get('2.5.29.19');if(i>0){check(c.ca&&bc);const a=expect(der(bc.value),16,true).children;check(a.length>=1&&a.length<=2&&expect(a[0],1).data.equals(Buffer.from([255])));if(a.length===2)check(integer(a[1])>=BigInt(i-1));}
  const ku=ex[i].get('2.5.29.15');if(ku){const b=expect(der(ku.value),3).data;check(b.length>=2&&b[0]<8&&(b[1]&(i===0?128:4))!==0);}
  if(i<chain.length-1)check(c.checkIssued(chain[i+1])&&c.verify(chain[i+1].publicKey),'Invalid certificate path');
  low=Math.max(low,Date.parse(c.validFrom));high=Math.min(high,Date.parse(c.validTo));
 });
 if(fresh){const now=Date.now();check(low<=high&&low<=now+cfg.skewSeconds*1000&&high>=now-cfg.skewSeconds*1000);}
 const d=expect(der(ex[0].get(OID)!.value),16,true).children;check(d.length===8);
 const profile=Number(integer(d[1],10));check([1,2].includes(profile)&&integer(d[3],10)===BigInt(profile));
 check(expect(d[4],4).data.equals(challenge));const sw=tags(d[6]),hw=tags(d[7]);check([...sw.keys()].every(k=>!hw.has(k)));
 const num=(i:number)=>{check(hw.has(i));return integer(hw.get(i)!);};
 const only=(i:number,x:bigint)=>{const a=expect(hw.get(i)!,17,true).children;check(a.length===1&&integer(a[0])===x);};
 const limit=hw.get(405)??sw.get(405);check(limit&&integer(limit)===1n,'Invalid or missing usageCountLimit');const usageLimit=hw.has(405)?'hardware':'software';only(1,2n);only(5,4n);check(num(2)===3n&&num(3)===256n&&num(10)===1n&&num(702)===0n);
 const boot=expect(hw.get(704)!,16,true).children;check(boot.length>=3&&boot.length<=4&&expect(boot[1],1).data.equals(Buffer.from([255]))&&integer(boot[2],10)===0n);
 const text=(i:number)=>{const b=expect(hw.get(i)!,4).data;check(b.length>0&&b.length<=256);return new TextDecoder('utf-8',{fatal:true,ignoreBOM:true}).decode(b);};
 const brand=text(710),model=text(717);observe?.({brand,model,profile,usageLimit});check(num(706)>=BigInt(cfg.minPatch));
 const rule=cfg.models.find(r=>r.brand===brand&&r.model===model&&r.profile===profile&&r.usageLimit===usageLimit);
 if(fresh&&rule?.revoked)throw new IssuerAttestationError('MODEL_REVOKED');
 if(!rule)throw new IssuerAttestationError('MODEL_NOT_LISTED');
 if(!rule.qualified&&!cfg.allowExperimental)throw new IssuerAttestationError('MODEL_NOT_QUALIFIED');
 if(fresh&&!rule.newKeys)throw new IssuerAttestationError('NEW_KEYS_DISABLED');
 return {brand,model,profile,serials:chain.map(c=>BigInt('0x'+c.serialNumber).toString(16).padStart(Math.ceil(BigInt('0x'+c.serialNumber).toString(16).length/2)*2,'0')),experimental:!rule.qualified||usageLimit==='software',usageLimit};
}
