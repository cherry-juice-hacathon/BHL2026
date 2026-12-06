import {Body,Controller,Header,Post,BadRequestException,GoneException,StreamableFile} from '@nestjs/common';
import {Cbor,check,decode,encode} from '../protocol/cbor';
import {Issuer,ExpiredMintChallenge,RegistrationAudit} from './issuer';
import {IssuerAttestationError} from './attestation';
export function binary(body:unknown,fn:(v:Cbor)=>Cbor):StreamableFile{try{check(Buffer.isBuffer(body));return new StreamableFile(encode(fn(decode(body))),{type:'application/cbor'});}catch(e){if(e instanceof IssuerAttestationError)throw new BadRequestException({statusCode:400,code:e.code,message:'Device attestation or model/profile policy rejected'});if(e instanceof ExpiredMintChallenge)throw new GoneException('Mint challenge expired');throw new BadRequestException('Invalid or ineligible protocol request');}}
@Controller('v1')
export class IssuerController{
 constructor(private readonly issuer:Issuer){}
 private registration(stage:string,body:unknown,fn:(v:Cbor,audit:RegistrationAudit)=>Cbor):StreamableFile{
  const audit:RegistrationAudit={};
  let decoded=false;
  try{return binary(body,v=>{decoded=true;try{const result=fn(v,audit);this.issuer.logRegistration(stage,'SUCCESS',stage==='CHALLENGE'?'CHALLENGE_ISSUED':'REGISTERED',audit);return result;}catch(e){this.issuer.logRegistration(stage,'REJECTED',e instanceof IssuerAttestationError?e.code:audit.reason??'INVALID_REQUEST',audit);throw e;}});}catch(e){if(!decoded)this.issuer.logRegistration(stage,'REJECTED','INVALID_REQUEST',audit);throw e;}
 }
 @Post('wallet/diagnostic') @Header('Content-Type','application/cbor') diagnostic(@Body() body:unknown){return binary(body,v=>this.issuer.registrationDiagnostic(v));}
 @Post('wallet/challenge') @Header('Content-Type','application/cbor') challenge(@Body() body:unknown){return this.registration('CHALLENGE',body,(v,audit)=>this.issuer.registrationChallenge(v,audit));}
 @Post('device/compatibility') @Header('Content-Type','application/cbor') compatibility(@Body() body:unknown){return binary(body,v=>this.issuer.deviceCompatibility(v));}
 @Post('wallet/register') @Header('Content-Type','application/cbor') register(@Body() body:unknown){return this.registration('REGISTER',body,(v,audit)=>this.issuer.register(v,audit));}
 @Post('mint/challenge') @Header('Content-Type','application/cbor') mintChallenge(@Body() body:unknown){return binary(body,v=>this.issuer.mintChallenge(v));}
 @Post('mint') @Header('Content-Type','application/cbor') mint(@Body() body:unknown){return binary(body,v=>this.issuer.mint(v));}
 @Post('trust') @Header('Content-Type','application/cbor') trust(@Body() body:unknown){return binary(body,()=>this.issuer.trust());}
}
