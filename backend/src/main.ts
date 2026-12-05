import {NestFactory} from '@nestjs/core';
import {raw,json} from 'express';
import {AppModule} from './app.module';
async function bootstrap(){const app=await NestFactory.create(AppModule,{bodyParser:false});app.use(raw({type:'application/cbor',limit:'1mb'}));app.use(json({type:'application/json',limit:'16kb'}));await app.listen(process.env.PORT??3000);}
void bootstrap();
