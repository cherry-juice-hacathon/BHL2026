import {AdminSessions,ADMIN_COOKIE} from './admin-session';
describe('web admin sessions',()=>{
 test('password, cookie and CSRF are independent and logout invalidates session',()=>{
  let t=1000;const s=new AdminSessions('independent-long-password',()=>t);
  expect(()=>s.login('wrong')).toThrow();const a=s.login('independent-long-password'),cookie=ADMIN_COOKIE+'='+a.token;
  expect(s.get(cookie).csrf).toBe(a.csrf);expect(()=>s.get(cookie,'wrong',true)).toThrow();expect(s.get(cookie,a.csrf,true).token).toBe(a.token);
  s.logout(a.token);expect(()=>s.get(cookie)).toThrow();
 });
 test('disabled login, rate limiting, idle expiration',()=>{
  expect(()=>new AdminSessions().login('any')).toThrow();let t=1000;const s=new AdminSessions('independent-long-password',()=>t);
  for(let i=0;i<10;i++)expect(()=>s.login('wrong')).toThrow();
  expect(()=>s.login('independent-long-password')).toThrow();t+=300001;
  const a=s.login('independent-long-password');t+=1800001;expect(()=>s.get(ADMIN_COOKIE+'='+a.token)).toThrow();
 });
});