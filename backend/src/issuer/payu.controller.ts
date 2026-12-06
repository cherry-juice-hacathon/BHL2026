import {BadRequestException,Body,Controller,Get,Header,Headers,HttpCode,Ip,Post,ServiceUnavailableException,StreamableFile} from '@nestjs/common';
import {check,decode,encode,Cbor} from '../protocol/cbor';
import {Issuer} from './issuer';
import {PayuTopups,PayuUnavailable} from './payu';
@Controller('v1/topup')
export class PayuController{
 private readonly topups:PayuTopups;
 constructor(issuer:Issuer){this.topups=new PayuTopups(issuer);}
 private async binary(body:unknown,fn:(v:Cbor)=>Promise<Cbor>){
  try{check(Buffer.isBuffer(body));return new StreamableFile(encode(await fn(decode(body))),{type:'application/cbor'});}
  catch(e){if(e instanceof PayuUnavailable)throw new ServiceUnavailableException('PayU Sandbox unavailable');throw new BadRequestException('Invalid or ineligible top-up');}
 }
 @Post('create') @HttpCode(200) create(@Body() body:unknown,@Ip() ip:string){return this.binary(body,v=>this.topups.create(v,ip));}
 @Post('status') @HttpCode(200) status(@Body() body:unknown){return this.binary(body,v=>this.topups.status(v));}
 @Post('payu/notify') @HttpCode(200) async notify(@Body() body:unknown,@Headers('openpayu-signature') signature:string|undefined){
  try{check(Buffer.isBuffer(body));await this.topups.notify(body,signature);return 'OK';}
  catch(e){if(e instanceof PayuUnavailable)throw new ServiceUnavailableException('PayU Sandbox unavailable');throw new BadRequestException('Invalid PayU notification');}
 }
 @Get('payu/return') @Header('Content-Type','text/html; charset=utf-8') @Header('Cache-Control','no-store') @Header('Content-Security-Policy',"default-src 'none'; style-src 'unsafe-inline'; frame-ancestors 'none'") checkoutReturn(){
  return '<!doctype html><html lang="pl"><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1"><title>UnplugPay – PayU Sandbox</title><body style="font:18px system-ui;background:#edf3ef;color:#06352b;padding:32px;max-width:480px;margin:auto"><h1>Wróć do UnplugPay</h1><p>To płatność testowa. Zamknij tę kartę i w aplikacji wybierz „Sprawdź doładowanie”. Saldo zostanie zaktualizowane po potwierdzeniu płatności przez PayU i emisji monety.</p></body></html>';
 }
}
