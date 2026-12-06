import {createPrivateKey,createPublicKey,KeyObject,X509Certificate} from 'node:crypto';
import {readFileSync} from 'node:fs';
import {AttestationConfig,ModelRule} from './attestation';
import {Cbor,check,rec} from '../protocol/cbor';
import {id,pub} from '../protocol/crypto';
export interface PayuSandboxConfig {posId:string;clientId:string;clientSecret:string;secondKey:string;publicBaseUrl:string}
export interface Config {payu?:PayuSandboxConfig;network:Buffer;key:KeyObject;spki:Buffer;database:string;attestation:AttestationConfig;policy:Cbor;adminToken:string;issueBudget:bigint;adminPassword?:string;allowDemoReset?:boolean;}
export function loadConfig(env=process.env):Config{
 const required=(k:string)=>{const v=env[k];check(v,'Missing '+k);return v;};
 const h=required('OTC_NETWORK_ID');check(/^[0-9a-f]{64}$/i.test(h));const network=Buffer.from(h,'hex');
 const key=createPrivateKey(readFileSync(required('OTC_ISSUER_KEY_FILE')));const spki=createPublicKey(key).export({format:'der',type:'spki'}) as Buffer;pub(spki);
 const mode=env.OTC_MODE??'TEST';check(mode==='TEST'||mode==='MOCK');
 const mockId=id('OTC/MOCK-NETWORK/v1',spki);
 check(mode==='MOCK'?network.equals(mockId):!network.equals(mockId),'Invalid MOCK network separation');
 const roots=(JSON.parse(required('OTC_ROOT_FILES')) as string[]).map(p=>new X509Certificate(readFileSync(p)).raw);check(roots.length>0);
 const models=JSON.parse(required('OTC_MODELS')) as ModelRule[];check(Array.isArray(models)&&models.every(m=>typeof m.brand==='string'&&typeof m.model==='string'&&[1,2].includes(m.profile)&&typeof m.newKeys==='boolean'&&typeof m.qualified==='boolean'&&(m.usageLimit==='hardware'||m.usageLimit==='software')));
 check(new Set(models.map(m=>JSON.stringify([m.brand,m.model,m.profile,m.usageLimit]))).size===models.length);
 const minPatch=Number(required('OTC_MIN_OS_PATCH'));check(Number.isInteger(minPatch)&&minPatch>0);
 const adminToken=required('OTC_ADMIN_TOKEN');check(adminToken.length>=32);
 const adminPassword=env.OTC_ADMIN_PASSWORD_FILE?readFileSync(env.OTC_ADMIN_PASSWORD_FILE,'utf8').trimEnd():undefined;
 if(adminPassword!==undefined)check(adminPassword.length>=16&&adminPassword.length<=256&&adminPassword!==adminToken,'Invalid independent web admin password');
 const issueBudget=BigInt(env.OTC_ISSUE_BUDGET??'50000');check(issueBudget>0n&&issueBudget<=50000n);
 let payu:PayuSandboxConfig|undefined;
 if(env.PAYU_SANDBOX_POS_ID){const posId=required('PAYU_SANDBOX_POS_ID'),clientId=env.PAYU_SANDBOX_CLIENT_ID??posId;check(/^\d{1,20}$/.test(posId)&&/^\d{1,20}$/.test(clientId));
 const clientSecret=readFileSync(required('PAYU_SANDBOX_CLIENT_SECRET_FILE'),'utf8').trim(),secondKey=readFileSync(required('PAYU_SANDBOX_SECOND_KEY_FILE'),'utf8').trim();check(clientSecret.length>=16&&secondKey.length>=16);
 const url=new URL(required('PAYU_PUBLIC_BASE_URL'));check(url.protocol==='https:'&&!url.username&&!url.password&&!url.search&&!url.hash&&url.pathname==='/');
 payu={posId,clientId,clientSecret,secondKey,publicBaseUrl:url.origin};}
 return {payu,network,key,spki,database:required('OTC_DB'),attestation:{roots,models,minPatch,allowExperimental:env.OTC_ALLOW_EXPERIMENTAL==='1',skewSeconds:86400,mock:mode==='MOCK'},
 policy:rec(1n,20000n,8n,50000n,262144n,128n,8n,604800n,65536n,86400n),adminToken,issueBudget,adminPassword,allowDemoReset:env.OTC_ALLOW_DEMO_RESET==='1'};
}
