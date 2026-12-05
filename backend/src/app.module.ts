import {Module} from '@nestjs/common';
import {HealthController} from './health/health.controller';
import {IssuerController} from './issuer/issuer.controller';
import {Issuer} from './issuer/issuer';
import {loadConfig} from './issuer/config';
import {LedgerDb} from './issuer/db';
@Module({controllers:[HealthController,IssuerController],providers:[{provide:Issuer,useFactory:()=>{const cfg=loadConfig();return new Issuer(cfg,new LedgerDb(cfg));}}]})
export class AppModule {}
