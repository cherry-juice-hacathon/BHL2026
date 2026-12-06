import {Body,Controller,Header,Post,BadRequestException,GoneException,StreamableFile} from '@nestjs/common';
import {Cbor,check,decode,encode} from '../protocol/cbor';
import {Issuer,ExpiredMintChallenge} from './issuer';
import {IssuerAttestationError} from './attestation';
export function binary(body:unknown,fn:(v:Cbor)=>Cbor):StreamableFile{try{check(Buffer.isBuffer(body));return new StreamableFile(encode(fn(decode(body))),{type:'application/cbor'});}catch(e){if(e instanceof IssuerAttestationError)throw new BadRequestException({statusCode:400,code:e.code,message:'Device attestation or model/profile policy rejected'});if(e instanceof ExpiredMintChallenge)throw new GoneException('Mint challenge expired');throw new BadRequestException('Invalid or ineligible protocol request');}}
@Controller('v1')
export class IssuerController{
 constructor(private readonly issuer:Issuer){}
 @Post('wallet/challenge') @Header('Content-Type','application/cbor') challenge(@Body() body:unknown){return binary(body,v=>this.issuer.registrationChallenge(v));}
 @Post('device/compatibility') @Header('Content-Type','application/cbor') compatibility(@Body() body:unknown){return binary(body,v=>this.issuer.deviceCompatibility(v));}
 @Post('wallet/register') @Header('Content-Type','application/cbor') register(@Body() body:unknown){return binary(body,v=>this.issuer.register(v));}
 @Post('mint/challenge') @Header('Content-Type','application/cbor') mintChallenge(@Body() body:unknown){return binary(body,v=>this.issuer.mintChallenge(v));}
 @Post('mint') @Header('Content-Type','application/cbor') mint(@Body() body:unknown){return binary(body,v=>this.issuer.mint(v));}
 @Post('trust') @Header('Content-Type','application/cbor') trust(@Body() body:unknown){return binary(body,()=>this.issuer.trust());}
}
