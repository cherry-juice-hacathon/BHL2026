package pl.cherryjuice.otc.protocol

import java.security.MessageDigest
import java.security.SecureRandom
import pl.cherryjuice.otc.protocol.ProtocolSchema.Type

/** All domain separators from §4.2. Hashes exclude signatures. */
object ProtocolIds {
    private fun hash(b: ByteArray) = Bytes.of(MessageDigest.getInstance("SHA-256").digest(b))
    private fun domain(name: String,vararg fields: Cbor) = CborCodec.encode(Cbor.Arr(listOf(Cbor.Text(name))+fields))
    private fun id(b: Bytes): Cbor.Bstr { require(b.size==32); return Cbor.Bstr(b) }
    private fun bodyHash(name: String,type: Type,body: Cbor,l: ProtocolSchema.Limits) =
        hash(domain(name,ProtocolSchema.validate(type,body,l)))
    fun nonce() = Bytes.of(ByteArray(32).also { SecureRandom().nextBytes(it) })
    fun mintId(body: Cbor,l: ProtocolSchema.Limits=ProtocolSchema.Limits())=bodyHash("OTC/MINT/v1",Type.MINT_BODY,body,l)
    fun txId(body: TxBody,l: ProtocolSchema.Limits=ProtocolSchema.Limits())=txId(body.toCbor(l),l)
    fun txId(body: Cbor,l: ProtocolSchema.Limits=ProtocolSchema.Limits())=bodyHash("OTC/TX/v1",Type.TX_BODY,body,l)
    fun coinId(originId: Bytes,index: ULong)=hash(domain("OTC/OUT/v1",id(originId),Cbor.UInt(index)))
    fun keyId(spki: Bytes)=hash(spki.copy())
    fun proofId(body: Cbor,l: ProtocolSchema.Limits=ProtocolSchema.Limits())=bodyHash("OTC/ATTEST/v1",Type.KEY_PROOF,body,l)
    fun offerId(body: Cbor)=bodyHash("OTC/OFFER/v1",Type.OFFER_BODY,body,ProtocolSchema.Limits())
    fun walletId(spki: Bytes)=hash(domain("OTC/WALLET/v1",Cbor.Bstr(spki)))
    fun trustId(body: Cbor)=bodyHash("OTC/TRUST/v1",Type.TRUST_BODY,body,ProtocolSchema.Limits())
    fun policyHash(body: Cbor)=bodyHash("OTC/POLICY/v1",Type.POLICY,body,ProtocolSchema.Limits())
    fun redeemId(body: Cbor)=bodyHash("OTC/REDEEM-ID/v1",Type.REDEEM_BODY,body,ProtocolSchema.Limits())
    fun refreshId(body: Cbor,l: ProtocolSchema.Limits=ProtocolSchema.Limits())=bodyHash("OTC/REFRESH-ID/v1",Type.REFRESH_BODY,body,l)
    fun certHash(der: Bytes)=hash(der.copy())
    fun mintMessage(mintId: Bytes)=domain("OTC/MINT-SIGN/v1",id(mintId))
    fun spendMessage(txId: Bytes,coinId: Bytes)=domain("OTC/SPEND/v1",id(txId),id(coinId))
    fun offerMessage(offerId: Bytes)=domain("OTC/OFFER-SIGN/v1",id(offerId))
    fun redeemMessage(redeemId: Bytes,coinId: Bytes)=domain("OTC/REDEEM/v1",id(redeemId),id(coinId))
    fun refreshMessage(refreshId: Bytes,coinId: Bytes)=domain("OTC/REFRESH/v1",id(refreshId),id(coinId))
    fun ackMessage(sessionId: Bytes,txId: Bytes,coinId: Bytes)=domain("OTC/ACK/v1",id(sessionId),id(txId),id(coinId))
    fun sessionId(nonceA: Bytes,nonceB: Bytes,token: String,endpointA: String,endpointB: String): Bytes {
        val context=record(id(nonceA),id(nonceB),Cbor.Text(token),Cbor.Text(endpointA),Cbor.Text(endpointB))
        ProtocolSchema.validate(Type.SESSION_CONTEXT,context)
        return hash(domain("OTC/SESSION/v1",id(nonceA),id(nonceB),Cbor.Text(token),Cbor.Text(endpointA),Cbor.Text(endpointB)))
    }
    fun sessionAuthMessage(network: Bytes,session: Bytes,a: Bytes,b: Bytes,role: ULong): ByteArray {
        require(role==1uL || role==2uL)
        return domain("OTC/SESSION-AUTH/v1",id(network),id(session),id(a),id(b),Cbor.UInt(role))
    }
    fun readyMessage(body: Cbor)=domain("OTC/READY/v1",ProtocolSchema.validate(Type.READY_BODY,body))
    fun resumeMessage(network: Bytes,session: Bytes,original: Bytes,tx: Bytes,coin: Bytes,a: Bytes,b: Bytes)=
        domain("OTC/RESUME/v1",id(network),id(session),id(original),id(tx),id(coin),id(a),id(b))
    fun registrationMessage(challenge: Bytes,spki: Bytes)=domain("OTC/REGISTER/v1",id(challenge),Cbor.Bstr(spki))
    fun trustMessage(trustId: Bytes)=domain("OTC/TRUST-SIGN/v1",id(trustId))
    fun bindingMessage(body: Cbor)=domain("OTC/BIND/v1",ProtocolSchema.validate(Type.KEY_BINDING_BODY,body))
    fun policyMessage(policyHash: Bytes)=domain("OTC/POLICY-SIGN/v1",id(policyHash))
    fun settlementMessage(body: Cbor,l: ProtocolSchema.Limits=ProtocolSchema.Limits(),limits: CborLimits=CborLimits())=
        domain("OTC/SETTLEMENT/v1",id(hash(CborCodec.encode(ProtocolSchema.validate(Type.SETTLEMENT_BODY,body,l),limits))))
}
