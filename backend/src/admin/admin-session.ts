import {createHash,randomBytes,timingSafeEqual} from 'node:crypto';
import {HttpException,UnauthorizedException,ServiceUnavailableException,ForbiddenException} from '@nestjs/common';

const digest=(s:string)=>createHash('sha256').update(s).digest();
export const ADMIN_COOKIE='__Host-unplugpay-admin';
type Session={csrf:string;expires:number;idle:number};
/** Single-instance demo session store. No password/token in browser storage or logs. */
export class AdminSessions {
 private sessions=new Map<string,Session>();
 private failures=0;
 private window=0;
 constructor(private readonly password?:string,private readonly clock=()=>Date.now()){}
 private clean(){const t=this.clock();for(const [k,s] of this.sessions)if(s.expires<=t||s.idle<=t)this.sessions.delete(k);}
 verifyPassword(password:unknown){
  if(!this.password)throw new ServiceUnavailableException('Panel disabled');
  const t=this.clock();if(t>=this.window){this.window=t+300000;this.failures=0;}
  if(this.failures>=10)throw new HttpException('Try again later',429);
  if(typeof password!=='string'||password.length>256||!timingSafeEqual(digest(password),digest(this.password))){this.failures++;throw new UnauthorizedException('Invalid credentials');}
 }
 login(password:unknown){
  this.verifyPassword(password);const t=this.clock();
  this.clean();if(this.sessions.size>=100)throw new ServiceUnavailableException('Session capacity');
  const token=randomBytes(32).toString('hex'),csrf=randomBytes(32).toString('hex');
  this.sessions.set(token,{csrf,expires:t+28800000,idle:t+1800000});return {token,csrf};
 }
 get(cookie:string|undefined,csrf?:string,write=false){
  this.clean();const matches=(cookie??'').split(';').map(x=>x.trim()).filter(x=>x.startsWith(ADMIN_COOKIE+'='));
  const token=matches.length===1?matches[0].slice(ADMIN_COOKIE.length+1):'';
  const session=this.sessions.get(token);if(!session)throw new UnauthorizedException();
  if(write&&(!csrf||!timingSafeEqual(digest(csrf),digest(session.csrf))))throw new ForbiddenException('CSRF');
  session.idle=this.clock()+1800000;return {token,csrf:session.csrf};
 }
 logout(token:string){this.sessions.delete(token);}
}
