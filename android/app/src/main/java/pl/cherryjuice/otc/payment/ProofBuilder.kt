package pl.cherryjuice.otc.payment

import pl.cherryjuice.otc.crypto.CoinKey
import pl.cherryjuice.otc.crypto.Ecdsa
import pl.cherryjuice.otc.issuer.WalletIdentity
import pl.cherryjuice.otc.proof.*
import pl.cherryjuice.otc.protocol.*
import pl.cherryjuice.otc.protocol.ProtocolSchema.Type
import pl.cherryjuice.otc.wallet.*

/** Canonical deduplicated proof tables. Conflicting definitions fail closed. */
internal class ProofBuilder {
    private val tables=List(8){linkedMapOf<Cbor,Cbor>()}
    private fun put(table:Int,id:Bytes,value:Cbor) {
        val key=b(id)
        val existing=tables[table][key]
        require(existing==null || existing==value) { "Conflicting proof definition" }
        tables[table][key]=value
    }
    fun merge(encoded:ByteArray) {
        val bundle=ProtocolSchema.decode(Type.PROOF_BUNDLE,encoded,structuralLimits,storageLimits)
        (0..7).forEach { i -> bundle[i].dict().values.forEach { (k,v)->put(i,k.bytesValue(),v) } }
    }
    fun cert(identity:WalletIdentity)=put(6,identity.walletId,identity.cert)
    fun policy(signed:Cbor.Dict)=put(7,ProtocolIds.policyHash(signed[0]),signed)
    fun offer(body:Cbor.Dict,cert:Cbor.Dict,sig:ByteArray)=put(2,ProtocolIds.offerId(body),record(body,cert,bytes(sig)))
    fun output(key:CoinKey,identity:WalletIdentity,network:Bytes,amount:ULong,
               sign:(ByteArray)->ByteArray):Output {
        val hashes=key.proof.chainDer.map { der ->
            val raw=Bytes.of(der);ProtocolIds.certHash(raw).also { put(4,it,b(raw)) }
        }
        val spki=Bytes.of(key.proof.spki);val challenge=Bytes.of(key.proof.challenge)
        val proof=KeyProof(spki,hashes,challenge).toCbor(structuralLimits)
        val pid=ProtocolIds.proofId(proof,structuralLimits)
        val binding=record(uint(1),b(network),b(spki),b(pid),b(identity.walletId),b(challenge))
        put(3,pid,proof);put(5,pid,record(binding,bytes(sign(ProtocolIds.bindingMessage(binding)))))
        cert(identity)
        return Output(amount,spki,pid,identity.walletId)
    }
    fun build():ByteArray=ProtocolSchema.encode(Type.PROOF_BUNDLE,record(*tables.map{Cbor.Dict(it.toMap())}.toTypedArray()),structuralLimits,storageLimits)
}
