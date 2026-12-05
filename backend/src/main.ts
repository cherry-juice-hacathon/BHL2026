import {NestFactory} from '@nestjs/core';
import {raw} from 'express';
import {AppModule} from './app.module';
async function bootstrap(){const app=await NestFactory.create(AppModule,{bodyParser:false});app.use(raw({type:'application/cbor',limit:'1mb'}));await app.listen(process.env.PORT??3000);}
void bootstrap();
