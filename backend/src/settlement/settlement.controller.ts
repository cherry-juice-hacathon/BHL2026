import {Body,Controller,Header,Post} from '@nestjs/common';
import {binary} from '../issuer/issuer.controller';
import {Settlement} from './settlement';
@Controller('v1/settlement')
export class SettlementController{
 constructor(private readonly settlement:Settlement){}
 @Post('chunk') @Header('Content-Type','application/cbor') chunk(@Body() body:unknown){return binary(body,v=>this.settlement.chunk(v));}
 @Post('result') @Header('Content-Type','application/cbor') result(@Body() body:unknown){return binary(body,v=>this.settlement.result(v));}
}
