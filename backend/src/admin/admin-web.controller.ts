import {applyDecorators,Body,Controller,Get,Post,Param,Query,Headers,Res,Header,HttpCode,BadRequestException,ForbiddenException,StreamableFile,NotFoundException} from '@nestjs/common';
import type {Response} from 'express';
import {readFileSync} from 'node:fs';
import {join} from 'node:path';
import {Issuer,now} from '../issuer/issuer';
import {AdminController} from './admin.controller';
import {AdminSessions,ADMIN_COOKIE} from './admin-session';
import {at,uint,check} from '../protocol/cbor';

const secureHeaders=()=>applyDecorators(
 Header('Cache-Control','no-store'),Header('X-Content-Type-Options','nosniff'),
 Header('X-Frame-Options','DENY'),Header('Referrer-Policy','no-referrer'),
 Header('Content-Security-Policy',"default-src 'none'; script-src 'self'; style-src 'self'; connect-src 'self'; img-src 'self'; base-uri 'none'; form-action 'self'; frame-ancestors 'none'"));
@Controller('admin')
export class AdminWebController {
 private readonly sessions:AdminSessions;
 private readonly admin:AdminController;
 constructor(private readonly issuer:Issuer){this.sessions=new AdminSessions(issuer.cfg.adminPassword);this.admin=new AdminController(issuer);}
 private note(kind:string,ref:string){return this.issuer.db.get('SELECT note FROM admin_notes WHERE kind=? AND ref=?',kind,ref)?.note??'';}
 private get bearer(){return 'Bearer '+this.issuer.cfg.adminToken;}
 private asset(name:string,type:string){return new StreamableFile(readFileSync(join(process.cwd(),'admin-web',name)),{type});}
 @secureHeaders() @Get() home(){return this.asset('index.html','text/html; charset=utf-8');}
 @secureHeaders() @Get('style.css') css(){return this.asset('style.css','text/css; charset=utf-8');}
 @secureHeaders() @Get('app.js') js(){return this.asset('app.js','application/javascript; charset=utf-8');}
 @secureHeaders() @Post('api/login') @HttpCode(200) login(@Body() body:unknown,@Headers('x-unplugpay-admin') marker:string|undefined,@Res({passthrough:true}) res:Response){
  if(marker!=='1')throw new ForbiddenException();
  const s=this.sessions.login((body as {password?:unknown}|null)?.password);
  res.cookie(ADMIN_COOKIE,s.token,{httpOnly:true,secure:true,sameSite:'strict',path:'/',maxAge:28800000});return {csrf:s.csrf};
 }
 @secureHeaders() @Get('api/session') session(@Headers('cookie') cookie?:string){return {csrf:this.sessions.get(cookie).csrf};}
 @secureHeaders() @Post('api/logout') @HttpCode(200) logout(@Headers('cookie') cookie:string|undefined,@Headers('x-csrf-token') csrf:string|undefined,@Res({passthrough:true}) res:Response){
  const s=this.sessions.get(cookie,csrf,true);this.sessions.logout(s.token);res.clearCookie(ADMIN_COOKIE,{httpOnly:true,secure:true,sameSite:'strict',path:'/'});return {ok:true};
 }
 @secureHeaders() @Get('api/data/:view') data(@Param('view') view:string,@Headers('cookie') cookie:string|undefined,@Query('after') after=''){
  this.sessions.get(cookie);if(typeof after!=='string'||after.length>128)throw new BadRequestException();const d=this.issuer.db;
  switch(view){
   case 'summary':return {...this.admin.summary(this.bearer),issuancePaused:this.issuer.issuancePaused(),budget:this.issuer.issuanceBudget().toString(),maxBudget:this.issuer.cfg.issueBudget.toString(),maxCoin:uint(at(this.issuer.cfg.policy,1)).toString(),maxWallet:uint(at(this.issuer.cfg.policy,3)).toString(),minPatch:this.issuer.cfg.attestation.minPatch,experimentalAllowed:this.issuer.cfg.attestation.allowExperimental,demoResetAllowed:this.issuer.cfg.allowDemoReset===true};
   case 'wallets':return this.admin.wallets(this.bearer,after).map(w=>({...w,issued:d.get('SELECT total FROM issuance WHERE wallet=?',w.id)?.total??'0',budget:this.issuer.walletBudget(w.id).toString(),customBudget:d.get('SELECT budget FROM wallet_limits WHERE wallet=?',w.id)?.budget??null,note:this.note('wallets',w.id)}));
   case 'coins':return this.admin.coins(this.bearer,after).map(x=>({...x,note:this.note('coins',x.id)}));
   case 'conflicts':return this.admin.conflicts(this.bearer,after).map(x=>({...x,note:this.note('conflicts',x.coin+x.second)}));
   case 'events':return this.admin.events(this.bearer,after||'0').map(x=>({...x,note:this.note('events',String(x.id))}));
   case 'reports':return d.all('SELECT hash,wallet,length(body) AS bytes,length(result) AS resultBytes FROM reports WHERE hash>? ORDER BY hash LIMIT 100',after).map(x=>({...x,note:this.note('reports',x.hash)}));
   case 'settlements':return d.all('SELECT id,kind,coin,wallet FROM online_results WHERE id>? ORDER BY id LIMIT 100',after).map(x=>({...x,note:this.note('settlements',x.id)}));
   case 'models':return this.issuer.modelVariants().map(m=>({...m,eligible:(m.qualified||this.issuer.cfg.attestation.allowExperimental)&&m.newKeys&&!m.revoked}));
   case 'registrations':return d.all('SELECT challenge,name,expires,used FROM registration WHERE challenge>? ORDER BY challenge LIMIT 100',after);
   case 'serials':return d.all('SELECT serial FROM revoked_serials WHERE serial>? ORDER BY serial LIMIT 100',after).map(x=>({...x,note:this.note('serials',x.serial)}));
   default:throw new NotFoundException();
  }
 }
 @secureHeaders() @Post('api/reset') @HttpCode(200) reset(@Headers('cookie') cookie:string|undefined,@Headers('x-csrf-token') csrf:string|undefined,@Body() body:unknown){
  this.sessions.get(cookie,csrf,true);
  if(this.issuer.cfg.allowDemoReset!==true)throw new ForbiddenException('Demo reset disabled');
  const b=body as {confirmation?:unknown;password?:unknown}|null;
  if(b?.confirmation!=='RESETUJ SYSTEM')throw new BadRequestException('Explicit confirmation required');
  this.sessions.verifyPassword(b.password);
  try{return this.issuer.resetDemo();}catch{throw new BadRequestException('Reset rejected; no partial deletion');}
 }
 @secureHeaders() @Post('api/action') @HttpCode(200) action(@Headers('cookie') cookie:string|undefined,@Headers('x-csrf-token') csrf:string|undefined,@Body() body:unknown){
  this.sessions.get(cookie,csrf,true);const b=body as Record<string,unknown>;const d=this.issuer.db;
  try{
   check(b&&typeof b==='object'&&!Array.isArray(b));
   if(b.action==='revoke'){const kind=b.kind;if(kind==='wallet')return this.admin.revoke(this.bearer,{kind,wallet:b.wallet});if(kind==='serial')return this.admin.revoke(this.bearer,{kind,serial:b.serial});if(kind==='model')return this.admin.revoke(this.bearer,{kind,brand:b.brand,model:b.model,profile:b.profile,usageLimit:b.usageLimit});throw Error();}
   return d.tx(()=>{
    let event:Record<string,unknown>;
    if(b.action==='variant_save'||b.action==='variant_archive'){
     const brand=b.brand,model=b.model,profile=b.profile,usage=b.usageLimit;
     check(typeof brand==='string'&&typeof model==='string'&&brand.trim()===brand&&model.trim()===model&&Buffer.byteLength(brand)>0&&Buffer.byteLength(brand)<=128&&Buffer.byteLength(model)>0&&Buffer.byteLength(model)<=128&&!/[\x00-\x1f\x7f]/.test(brand+model)&&(profile===1||profile===2)&&(usage==='hardware'||usage==='software'));
     const old=this.issuer.modelVariants().find(m=>m.brand===brand&&m.model===model&&m.profile===profile&&m.usageLimit===usage);
     check(!old?.revoked&&!d.get('SELECT 1 FROM revoked_models WHERE brand=? AND model=? AND profile=?',brand,model,profile));
     const archived=b.action==='variant_archive';
     if(archived)check(old);else check(typeof b.enabled==='boolean');
     const enabled=!archived&&b.enabled===true,qualified=!!old?.qualified||enabled;
     check(old||this.issuer.modelVariants().length<512,'Variant capacity');
     d.run('INSERT INTO model_variants(brand,model,profile,usage,qualified,new_keys,archived,revoked) VALUES(?,?,?,?,?,?,?,0) ON CONFLICT(brand,model,profile,usage) DO UPDATE SET qualified=excluded.qualified,new_keys=excluded.new_keys,archived=excluded.archived',brand,model,profile,usage,Number(qualified),Number(enabled),Number(archived));
     event={action:b.action,brand,model,profile,usageLimit:usage,qualified,enabled,archived};
    }else if(b.action==='model_save'||b.action==='model_archive'){
     const brand=b.brand,model=b.model,profile=b.profile;
     check(typeof brand==='string'&&typeof model==='string'&&brand.trim()===brand&&model.trim()===model&&Buffer.byteLength(brand)>0&&Buffer.byteLength(brand)<=128&&Buffer.byteLength(model)>0&&Buffer.byteLength(model)<=128&&!/[\x00-\x1f\x7f]/.test(brand+model)&&(profile===1||profile===2));
     check(!d.get('SELECT 1 FROM model_variants WHERE brand=? AND model=? AND profile=?',brand,model,profile),'Use variant actions');
     const old=this.issuer.models().find(m=>m.brand===brand&&m.model===model&&m.profile===profile);
     check(!d.get('SELECT 1 FROM revoked_models WHERE brand=? AND model=? AND profile=?',brand,model,profile));
     let qualified:boolean,enabled:boolean,archived:boolean;
     if(b.action==='model_archive'){check(old);qualified=old.qualified;enabled=false;archived=true;}
     else {check(typeof b.qualified==='boolean'&&typeof b.enabled==='boolean');check(!old?.qualified||b.qualified,'Historical qualification cannot be removed');qualified=b.qualified;enabled=b.enabled;archived=false;check(!enabled||qualified||this.issuer.cfg.attestation.allowExperimental);check(old||this.issuer.models().length<256,'Model capacity');}
     d.run('INSERT INTO managed_models VALUES(?,?,?,?,?,?) ON CONFLICT(brand,model,profile) DO UPDATE SET qualified=excluded.qualified,new_keys=excluded.new_keys,archived=excluded.archived',brand,model,profile,Number(qualified),Number(enabled),Number(archived));
     d.run('DELETE FROM enabled_models WHERE brand=? AND model=? AND profile=?',brand,model,profile);
     d.run('DELETE FROM disabled_models WHERE brand=? AND model=? AND profile=?',brand,model,profile);
     if(!enabled)d.run('INSERT OR IGNORE INTO disabled_models VALUES(?,?,?)',brand,model,profile);
     event={action:b.action,brand,model,profile,qualified,enabled,archived};
    }else if(b.action==='wallet_budget'){
     check(typeof b.wallet==='string'&&/^[a-f0-9]{64}$/.test(b.wallet)&&d.get('SELECT id FROM wallets WHERE id=?',b.wallet));
     if(b.budget===null)d.run('DELETE FROM wallet_limits WHERE wallet=?',b.wallet);
     else{check(typeof b.budget==='string'&&/^(0|[1-9][0-9]{0,5})$/.test(b.budget)&&BigInt(b.budget)<=this.issuer.cfg.issueBudget);d.run('INSERT INTO wallet_limits VALUES(?,?) ON CONFLICT(wallet) DO UPDATE SET budget=excluded.budget',b.wallet,b.budget);}
     event={action:'wallet_budget',wallet:b.wallet,budget:b.budget};
    }else if(b.action==='note'){
     check(typeof b.kind==='string'&&typeof b.ref==='string'&&b.ref.length<=128&&typeof b.note==='string'&&Buffer.byteLength(b.note)<=1024);
     const targets:Record<string,string>={wallets:'SELECT id FROM wallets WHERE id=?',coins:'SELECT id FROM coins WHERE id=?',conflicts:'SELECT coin FROM conflict_spends WHERE coin||spend=?',reports:'SELECT hash FROM reports WHERE hash=?',settlements:'SELECT id FROM online_results WHERE id=?',serials:'SELECT serial FROM revoked_serials WHERE serial=?',events:'SELECT id FROM outbox WHERE CAST(id AS TEXT)=?'};
     check(Object.prototype.hasOwnProperty.call(targets,b.kind)&&d.get(targets[b.kind],b.ref));
     if(b.note.trim()==='')d.run('DELETE FROM admin_notes WHERE kind=? AND ref=?',b.kind,b.ref);
     else d.run('INSERT INTO admin_notes VALUES(?,?,?) ON CONFLICT(kind,ref) DO UPDATE SET note=excluded.note',b.kind,b.ref,b.note.trim());
     event={action:'note',kind:b.kind,ref:b.ref,deleted:b.note.trim()===''};
    }else if(b.action==='quarantine'){
     check(typeof b.coin==='string'&&/^[a-f0-9]{64}$/.test(b.coin)&&d.get('SELECT id FROM coins WHERE id=?',b.coin));
     d.run('INSERT OR IGNORE INTO quarantine VALUES(?,?)',b.coin,'manual admin quarantine');
     d.run(`WITH RECURSIVE descendants(id) AS (SELECT coin FROM quarantine UNION SELECT links.child FROM links JOIN descendants ON links.parent=descendants.id) INSERT OR IGNORE INTO quarantine(coin,reason) SELECT id,'ancestor quarantine' FROM descendants`);
     event={action:'quarantine',coin:b.coin};
    }else if(b.action==='registration_delete'){
     check(typeof b.challenge==='string'&&/^[a-f0-9]{64}$/.test(b.challenge));
     const result=d.run('DELETE FROM registration WHERE challenge=? AND expires<?',b.challenge,now());check(Number(result.changes)===1);
     event={action:'registration_delete',challenge:b.challenge};
    }else if(b.action==='model_keys'){
     check(typeof b.enabled==='boolean');const m=this.issuer.models().find(m=>m.brand===b.brand&&m.model===b.model&&m.profile===b.profile);check(m);check(!d.get('SELECT 1 FROM model_variants WHERE brand=? AND model=? AND profile=?',m.brand,m.model,m.profile),'Use variant actions');
     if(b.enabled){check(!this.issuer.modelArchived(m));check(m.qualified||this.issuer.cfg.attestation.allowExperimental);check(!d.get('SELECT 1 FROM revoked_models WHERE brand=? AND model=? AND profile=?',m.brand,m.model,m.profile));d.run('DELETE FROM disabled_models WHERE brand=? AND model=? AND profile=?',m.brand,m.model,m.profile);d.run('INSERT OR IGNORE INTO enabled_models VALUES(?,?,?)',m.brand,m.model,m.profile);}
     else{d.run('DELETE FROM enabled_models WHERE brand=? AND model=? AND profile=?',m.brand,m.model,m.profile);d.run('INSERT OR IGNORE INTO disabled_models VALUES(?,?,?)',m.brand,m.model,m.profile);}
     event={action:'model_keys',brand:m.brand,model:m.model,profile:m.profile,enabled:b.enabled};
    }else if(b.action==='issuance'){
     check(typeof b.paused==='boolean'&&typeof b.budget==='string'&&/^[1-9][0-9]{0,5}$/.test(b.budget));check(BigInt(b.budget)<=this.issuer.cfg.issueBudget);
     for(const [k,v] of [['issuance_paused',b.paused?'1':'0'],['issuance_budget',b.budget]])d.run('INSERT INTO admin_settings VALUES(?,?) ON CONFLICT(k) DO UPDATE SET v=excluded.v',k,v);
     event={action:'issuance',paused:b.paused,budget:b.budget};
    }else if(b.action==='publish_trust'){event={action:'publish_trust'};}
    else throw Error();
    d.run('INSERT INTO outbox(kind,body,created) VALUES(?,?,?)','ADMIN_ACTION',JSON.stringify(event),now());
    if(['variant_save','variant_archive','model_save','model_archive','model_keys','quarantine','publish_trust'].includes(String(b.action)))this.issuer.publishTrust();
    return {ok:true,trustVersion:d.get('SELECT MAX(version) AS n FROM trust').n};
   });
  }catch{throw new BadRequestException('Operation rejected by issuer policy');}
 }
}
