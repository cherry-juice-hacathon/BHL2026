import {createHash,timingSafeEqual} from 'node:crypto';
import {isIP} from 'node:net';
import {Cbor,at,bin,check,fields,hex,rec,uint} from '../protocol/cbor';
import {domain,verify} from '../protocol/crypto';
import {PayuSandboxConfig} from './config';
import {Issuer,now} from './issuer';

// There is intentionally no production host switch. These are test OTC, not real bank balances.
const BASE='https://secure.snd.payu.com';
// The API origin and the hosted checkout origin are distinct in Sandbox.
const CHECKOUT_ORIGINS=new Set([BASE,'https://merch-prod.snd.payu.com']);
type Json=Record<string,unknown>;
function object(v:unknown):Json {check(v!==null&&typeof v==='object'&&!Array.isArray(v));return v as Json;}
function orderId(v:unknown):string {check(typeof v==='string'&&/^[A-Za-z0-9_-]{1,128}$/.test(v));return v;}
export function sandboxCheckoutUrl(v:unknown):string {
 check(typeof v==='string'&&v.length<=2048);const u=new URL(v);
 check(CHECKOUT_ORIGINS.has(u.origin)&&!u.username&&!u.password,'Invalid PayU Sandbox checkout origin');return u.href;
}
async function responseJson(r:Response):Promise<Json>{
 const reader=r.body?.getReader();check(reader);let total=0;const chunks:Uint8Array[]=[];
 try{while(true){const {done,value}=await reader.read();if(done)break;total+=value.length;check(total<=262144);chunks.push(value);}}
 finally{await reader.cancel().catch(()=>{});}
 return object(JSON.parse(Buffer.concat(chunks).toString('utf8')));
}
export class PayuUnavailable extends Error {}
export class PayuGateway{
 private token?:{value:string;expires:number};
 constructor(private cfg:PayuSandboxConfig,private request:typeof fetch=fetch){}
 private async call(path:string,init:RequestInit){
  try{return await this.request(BASE+path,{...init,redirect:'manual',signal:AbortSignal.timeout(10000)});}
  catch{throw new PayuUnavailable('PayU unavailable');}
 }
 private async oauth(){
  if(this.token&&this.token.expires>now())return this.token.value;
  const r=await this.call('/pl/standard/user/oauth/authorize',{method:'POST',headers:{'Content-Type':'application/x-www-form-urlencoded'},body:new URLSearchParams({grant_type:'client_credentials',client_id:this.cfg.clientId,client_secret:this.cfg.clientSecret})});
  if(!r.ok){await r.body?.cancel();throw new PayuUnavailable('PayU OAuth unavailable');}
  const j=await responseJson(r);
  check(typeof j.access_token==='string'&&j.access_token.length>0&&j.access_token.length<=8192&&typeof j.expires_in==='number'&&Number.isFinite(j.expires_in));
  this.token={value:j.access_token,expires:now()+Math.max(0,Math.min(3600,j.expires_in)-30)};return this.token.value;
 }
 private async authorized(path:string,method:string,body?:Json){
  const token=await this.oauth();const r=await this.call(path,{method,headers:{Authorization:'Bearer '+token,'Content-Type':'application/json',Accept:'application/json'},body:body===undefined?undefined:JSON.stringify(body)});
  if(r.status===401)this.token=undefined;
  return r;
 }
 async create(id:string,amount:string,ip:string){
  const customerIp=ip.startsWith('::ffff:')?ip.slice(7):ip;check(isIP(customerIp)!==0);
  const r=await this.authorized('/api/v2_1/orders','POST',{
   merchantPosId:this.cfg.posId,extOrderId:id,currencyCode:'PLN',totalAmount:amount,
   description:'UnplugPay – doładowanie testowe',customerIp,validityTime:'900',
   notifyUrl:this.cfg.publicBaseUrl+'/v1/topup/payu/notify',
   continueUrl:this.cfg.publicBaseUrl+'/v1/topup/payu/return',
   products:[{name:'UnplugPay – środki testowe',unitPrice:amount,quantity:'1',virtual:true}]
  });
  // PayU hosted checkout deliberately responds with 302 + JSON. Never follow it server-side.
  if(r.status!==302&&r.status!==201){
   let code='UNKNOWN';try{const status=object((await responseJson(r)).status);if(typeof status.statusCode==='string'&&/^[A-Z_]{1,80}$/.test(status.statusCode))code=status.statusCode;}catch{/* Do not log raw provider response. */}
   const correlation=r.headers.get('correlation-id');console.warn('PayU Sandbox order creation failed',r.status,code,correlation&&/^[a-f0-9-]{36}$/i.test(correlation)?correlation:'');
   throw new PayuUnavailable('PayU order creation unavailable');
  }
  const j=await responseJson(r);check(object(j.status).statusCode==='SUCCESS'&&j.extOrderId===id);
  return {order:orderId(j.orderId),url:sandboxCheckoutUrl(j.redirectUri)};
 }
 async retrieve(order:string):Promise<Json>{
  const r=await this.authorized('/api/v2_1/orders/'+encodeURIComponent(orderId(order)),'GET');
  if(!r.ok){await r.body?.cancel();throw new PayuUnavailable('PayU order status unavailable');}
  const j=await responseJson(r);check(Array.isArray(j.orders)&&j.orders.length===1);return object(j.orders[0]);
 }
}
/** PayU's documented raw-body MD5 signature; actual settlement is separately checked by OAuth GET. */
export function validNotification(raw:Buffer,header:string|undefined,secondKey:string):boolean{
 if(!header||header.length>1024||raw.length>65536)return false;
 const parts=new Map<string,string>();
 for(const part of header.split(';')){if(!part.trim())continue;const i=part.indexOf('=');if(i<=0)return false;const k=part.slice(0,i).trim(),v=part.slice(i+1).trim();if(parts.has(k))return false;parts.set(k,v);}
 const sig=parts.get('signature')??'';
 if(parts.get('algorithm')!=='MD5'||parts.get('content')!=='DOCUMENT'||!/^[a-f0-9]{32}$/i.test(sig))return false;
 return timingSafeEqual(Buffer.from(sig,'hex'),createHash('md5').update(raw).update(secondKey,'utf8').digest());
}
type Row={id:string;wallet:string;amount:string;pos_id:string;state:string;provider_order:string|null;redirect:string;last_create:number;updated:number;consumed_request:string|null};
export class PayuTopups{
 private gateway?:PayuGateway;
 constructor(private issuer:Issuer,request:typeof fetch=fetch){if(issuer.cfg.payu)this.gateway=new PayuGateway(issuer.cfg.payu,request);}
 private get cfg(){const cfg=this.issuer.cfg.payu;if(!cfg||!this.gateway)throw new PayuUnavailable('PayU Sandbox is not configured');return cfg;}
 private get db(){return this.issuer.db;}
 private row(id:string):Row|undefined{return this.db.get('SELECT * FROM payu_topups WHERE id=?',id);}
 private response(row:Row){return rec(Buffer.from(row.id,'hex'),BigInt(row.amount),row.state,row.state==='PENDING'||row.state==='WAITING_FOR_CONFIRMATION'?row.redirect:'');}
 private authenticated(v:Cbor,create:boolean){
  const [body,sig,cert]=fields(v,3),[network,wallet,id,amount]=fields(body,create?4:3);
  check(bin(network).equals(this.issuer.network));verify(bin(at(cert,2),1,512),domain(create?'OTC/PAYU-CREATE/v1':'OTC/PAYU-STATUS/v1',body),bin(sig,8,72));
  const w=this.issuer.registered(cert);check(hex(wallet)===w);return {wallet:w,id:hex(id),amount:amount===undefined?undefined:uint(amount,true)};
 }
 private owned(id:string,wallet:string){const row=this.row(id);check(row&&row.wallet===wallet&&row.pos_id===this.cfg.posId,'Unknown top-up');return row;}
 async create(v:Cbor,ip:string):Promise<Cbor>{
  const cfg=this.cfg,{id,wallet,amount}=this.authenticated(v,true);check(amount!==undefined);
  const row=this.db.tx(()=>{
   let existing=this.row(id);
   if(existing){check(existing.wallet===wallet&&existing.amount===amount.toString()&&existing.pos_id===cfg.posId);return existing;}
   if(this.issuer.issuancePaused()||amount>uint(at(this.issuer.cfg.policy,1)))return null;
   const total=BigInt(this.db.get('SELECT total FROM issuance WHERE wallet=?',wallet)?.total??'0');
   const held=this.db.all('SELECT c.amount FROM coins c LEFT JOIN spends s ON c.id=s.coin WHERE c.wallet=? AND s.coin IS NULL',wallet).reduce((n,x)=>n+BigInt(x.amount),0n);
   if(total+amount>this.issuer.walletBudget(wallet)||held+amount>uint(at(this.issuer.cfg.policy,3)))return null;
   check(!this.db.get("SELECT id FROM payu_topups WHERE wallet=? AND state NOT IN ('CANCELED','CONSUMED')",wallet),'Existing pending top-up');
   this.db.run("INSERT INTO payu_topups(id,wallet,amount,pos_id,state,created,updated) VALUES(?,?,?,?,'CREATING',?,?)",id,wallet,amount.toString(),cfg.posId,now(),now());
   return this.row(id)!;
  });
  // A definite pre-order policy refusal has no external side effect; the client may choose another amount.
  if(row===null)return rec(Buffer.from(id,'hex'),amount,'REJECTED','');
  if(row.provider_order)return this.response(await this.refresh(row));
  if(row.state!=='CREATING')return this.response(row);
  // Persist the unique extOrderId before contacting PayU. Retries reuse it, never create a new logical order.
  const allowed=this.db.tx(()=>Number(this.db.run("UPDATE payu_topups SET last_create=? WHERE id=? AND provider_order IS NULL AND state='CREATING' AND last_create<=?",now(),id,now()-15).changes)===1);
  if(!allowed)return this.response(this.owned(id,wallet));
  const created=await this.gateway!.create(id,row.amount,ip);
  return this.db.tx(()=>{
   const current=this.owned(id,wallet);check(!current.provider_order||current.provider_order===created.order);
   this.db.run("UPDATE payu_topups SET provider_order=?,redirect=?,state=CASE WHEN state='CREATING' THEN 'PENDING' ELSE state END,updated=? WHERE id=?",created.order,created.url,now(),id);
   return this.response(this.owned(id,wallet));
  });
 }
 async status(v:Cbor):Promise<Cbor>{
  const {id,wallet}=this.authenticated(v,false);return this.response(await this.refresh(this.owned(id,wallet)));
 }
 private async refresh(row:Row):Promise<Row>{
  if(!row.provider_order||['COMPLETED','CANCELED','CONSUMED'].includes(row.state))return row;
  return this.applyOrder(row.id,row.provider_order,await this.gateway!.retrieve(row.provider_order));
 }
 private applyOrder(id:string,provider:string,order:Json):Row{
  const cfg=this.cfg;
  return this.db.tx(()=>{
   const row=this.row(id);check(row&&row.pos_id===cfg.posId);
   check(order.orderId===provider&&order.extOrderId===row.id&&String(order.merchantPosId)===row.pos_id&&order.currencyCode==='PLN'&&String(order.totalAmount)===row.amount);
   check(!row.provider_order||row.provider_order===provider);
   const state=order.status==='NEW'?'PENDING':order.status;check(typeof state==='string'&&['PENDING','WAITING_FOR_CONFIRMATION','COMPLETED','CANCELED'].includes(state));
   if(state==='COMPLETED'&&order.capturedAmount!==undefined)check(String(order.capturedAmount)===row.amount);
   if(['COMPLETED','CANCELED','CONSUMED'].includes(row.state))return row;
   // Out-of-order notifications cannot regress a waiting-for-confirmation order to pending.
   const next=row.state==='WAITING_FOR_CONFIRMATION'&&state==='PENDING'?row.state:state;
   this.db.run('UPDATE payu_topups SET provider_order=?,state=?,updated=? WHERE id=?',provider,next,now(),id);
   return this.row(id)!;
  });
 }
 async notify(raw:Buffer,signature:string|undefined){
  const cfg=this.cfg;check(validNotification(raw,signature,cfg.secondKey),'Invalid PayU signature');
  const message=object(JSON.parse(raw.toString('utf8'))),order=object(message.order),external=order.extOrderId;
  check(typeof external==='string'&&/^[a-f0-9]{64}$/.test(external));const row=this.row(external);
  // Public Sandbox POS can receive unrelated notifications; do not reveal or mutate unknown orders.
  if(!row)return;
  const provider=orderId(order.orderId);check(!row.provider_order||row.provider_order===provider);
  if(['COMPLETED','CANCELED','CONSUMED'].includes(row.state))return;
  // Do not credit from notification body (or browser return), even when signed.
  this.applyOrder(row.id,provider,await this.gateway!.retrieve(provider));
 }
}
