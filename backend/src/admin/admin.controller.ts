import {Body,Controller,Get,Headers,Post,UnauthorizedException,BadRequestException,Query} from '@nestjs/common';
import {timingSafeEqual,createHash} from 'node:crypto';
import {Issuer,now} from '../issuer/issuer';
import {at,check,decode,uint} from '../protocol/cbor';
@Controller('v1/admin')
export class AdminController{
 constructor(private readonly issuer:Issuer){}
 private auth(header?:string){const digest=(s:string)=>createHash('sha256').update(s).digest();if(!header||!timingSafeEqual(digest(header),digest('Bearer '+this.issuer.cfg.adminToken)))throw new UnauthorizedException();}
 @Get('summary') summary(@Headers('authorization') token?:string){this.auth(token);const d=this.issuer.db;
  return d.tx(()=>{const amount=(q:string)=>d.all(q).reduce((a,r)=>a+BigInt(r.amount),0n).toString();
  return {network:this.issuer.network.toString('hex'),mode:this.issuer.cfg.attestation.mock?'MOCK':'TEST',currency:'OTC-TEST',wallets:d.get('SELECT COUNT(*) AS n FROM wallets').n,
   revokedWallets:d.get('SELECT COUNT(*) AS n FROM wallets WHERE revoked=1').n,coins:d.get('SELECT COUNT(*) AS n FROM coins').n,
   issued:amount('SELECT total AS amount FROM issuance'),knownUnspent:amount('SELECT c.amount FROM coins c LEFT JOIN spends s ON c.id=s.coin LEFT JOIN quarantine q ON c.id=q.coin WHERE s.coin IS NULL AND q.coin IS NULL'),
   redeemed:d.all("SELECT c.amount,r.entry FROM online_results r JOIN coins c ON c.id=r.coin WHERE r.kind='REDEEM'").filter(x=>uint(at(decode(Buffer.from(x.entry)),3))===1n).reduce((a,x)=>a+BigInt(x.amount),0n).toString(),
   conflicts:d.get('SELECT COUNT(*) AS n FROM conflict_spends').n,quarantined:d.get('SELECT COUNT(*) AS n FROM quarantine').n,trustVersion:d.get('SELECT MAX(version) AS n FROM trust').n};});
 }
 @Get('wallets') wallets(@Headers('authorization') token?:string,@Query('after') after=''){this.auth(token);return this.issuer.db.all('SELECT id,name,revoked FROM wallets WHERE id>? ORDER BY id LIMIT 100',after);}
 @Get('coins') coins(@Headers('authorization') token?:string,@Query('after') after=''){this.auth(token);return this.issuer.db.all('SELECT c.id,c.origin,c.wallet,c.amount,c.hardware,s.spend,s.kind,q.reason FROM coins c LEFT JOIN spends s ON c.id=s.coin LEFT JOIN quarantine q ON c.id=q.coin WHERE c.id>? ORDER BY c.id LIMIT 100',after);}
 @Get('conflicts') conflicts(@Headers('authorization') token?:string,@Query('after') after=''){this.auth(token);return this.issuer.db.all('SELECT c.coin,c.spend AS second,s.spend AS first,c.kind,s.kind AS firstKind,o.wallet,o.amount,o.hardware FROM conflict_spends c JOIN spends s ON s.coin=c.coin JOIN coins o ON o.id=c.coin WHERE c.coin||c.spend>? ORDER BY c.coin,c.spend LIMIT 100',after);}
 @Get('events') events(@Headers('authorization') token?:string,@Query('after') after='0'){this.auth(token);const n=Number(after);if(!Number.isSafeInteger(n)||n<0)throw new BadRequestException();return this.issuer.db.all('SELECT id,kind,body,created FROM outbox WHERE id>? ORDER BY id LIMIT 100',n);}
 @Post('revoke') revoke(@Headers('authorization') token:string|undefined,@Body() body:unknown){this.auth(token);try{
 const b=body as Record<string,unknown>;check(b&&typeof b==='object');const d=this.issuer.db;
 return d.tx(()=>{let changed=false;
 if(b.kind==='wallet'){check(typeof b.wallet==='string'&&/^[a-f0-9]{64}$/.test(b.wallet));check(d.get('SELECT id FROM wallets WHERE id=?',b.wallet));changed=Number(d.run('UPDATE wallets SET revoked=1 WHERE id=? AND revoked=0',b.wallet).changes)>0;}
 else if((b.kind==='new_keys'||b.kind==='model')&&b.usageLimit!==undefined){
  check(typeof b.brand==='string'&&typeof b.model==='string'&&(b.profile===1||b.profile===2)&&(b.usageLimit==='hardware'||b.usageLimit==='software'));
  const m=this.issuer.modelVariants().find(m=>m.brand===b.brand&&m.model===b.model&&m.profile===b.profile&&m.usageLimit===b.usageLimit);check(m);
  const revoked=b.kind==='model'||m.revoked;changed=b.kind==='model'?!m.revoked:m.newKeys;
  if(changed)d.run('INSERT INTO model_variants(brand,model,profile,usage,qualified,new_keys,archived,revoked) VALUES(?,?,?,?,?,0,?,?) ON CONFLICT(brand,model,profile,usage) DO UPDATE SET new_keys=0,revoked=excluded.revoked',m.brand,m.model,m.profile,m.usageLimit,Number(m.qualified),Number(m.archived),Number(revoked));
 }
 else if(b.kind==='new_keys'||b.kind==='model'){check(typeof b.brand==='string'&&typeof b.model==='string'&&(b.profile===1||b.profile===2));check(this.issuer.models().some(m=>m.brand===b.brand&&m.model===b.model&&m.profile===b.profile));if(b.kind==='new_keys')check(!d.get('SELECT 1 FROM model_variants WHERE brand=? AND model=? AND profile=?',b.brand,b.model,b.profile),'Use variant scope');const table=b.kind==='new_keys'?'disabled_models':'revoked_models';changed=Number(d.run('INSERT OR IGNORE INTO '+table+' VALUES(?,?,?)',b.brand,b.model,b.profile).changes)>0;}
 else if(b.kind==='serial'){check(typeof b.serial==='string'&&/^(?:[0-9a-f]{2}){1,32}$/.test(b.serial)&&!b.serial.startsWith('00'));changed=Number(d.run('INSERT OR IGNORE INTO revoked_serials VALUES(?)',b.serial).changes)>0;}
 else throw Error('Unknown revocation');
 if(changed){d.run('INSERT INTO outbox(kind,body,created) VALUES(?,?,?)','ADMIN_REVOCATION',JSON.stringify(b),now());this.issuer.publishTrust();}
 return {changed,trustVersion:d.get('SELECT MAX(version) AS n FROM trust').n};});
 }catch{throw new BadRequestException('Invalid revocation');}}
}
