import {readFileSync} from 'node:fs';
import {resolve} from 'node:path';
import {generateKeyPairSync} from 'node:crypto';
import {decode,encode} from './cbor';
import {coinId,domain,id,names,sign,verify} from './crypto';
const vectors=JSON.parse(readFileSync(resolve(__dirname,'../../../tests/protocol-vectors.json'),'utf8'));
test('shared positive CBOR and identifiers',()=>{
 for(const v of vectors.positive){if(v.cbor_hex){const b=Buffer.from(v.cbor_hex,'hex');expect(encode(decode(b))).toEqual(b);}
 if(v.name==='coin_id_index_zero')expect(coinId(Buffer.from(v.origin_id_hex,'hex'),0).toString('hex')).toBe(v.sha256_hex);
 if(v.name==='policy_hash')expect(id(names.policy,decode(Buffer.from(v.body_cbor_hex,'hex'))).toString('hex')).toBe(v.sha256_hex);
 if(v.name==='spend_message')expect(domain('OTC/SPEND/v1',Buffer.from(v.tx_id_hex,'hex'),Buffer.from(v.coin_id_hex,'hex')).toString('hex')).toBe(v.cbor_hex);}
});
test('all shared negative vectors',()=>{for(const v of vectors.negative)expect(()=>decode(Buffer.from(v.cbor_hex,'hex'))).toThrow();});
test('low-S signature and altered message',()=>{const {privateKey,publicKey}=generateKeyPairSync('ec',{namedCurve:'prime256v1'});const p=publicKey.export({format:'der',type:'spki'}) as Buffer;const m=Buffer.from('test');const s=sign(privateKey,m);expect(()=>verify(p,m,s)).not.toThrow();expect(()=>verify(p,Buffer.from('other'),s)).toThrow();});
