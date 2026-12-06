import {Settlement} from './settlement/settlement';
import {SettlementController} from './settlement/settlement.controller';
import {AdminWebController} from './admin/admin-web.controller';
import {AdminController} from './admin/admin.controller';
import {Module} from '@nestjs/common';
import {HealthController} from './health/health.controller';
import {PayuController} from './issuer/payu.controller';
import {IssuerController} from './issuer/issuer.controller';
import {Issuer} from './issuer/issuer';
import {loadConfig} from './issuer/config';
import {LedgerDb} from './issuer/db';
@Module({controllers:[HealthController,IssuerController,PayuController,SettlementController,AdminController,AdminWebController],providers:[{provide:Settlement,inject:[Issuer],useFactory:(issuer:Issuer)=>new Settlement(issuer)},{provide:Issuer,useFactory:()=>{const cfg=loadConfig();return new Issuer(cfg,new LedgerDb(cfg));}}]})
export class AppModule {}
