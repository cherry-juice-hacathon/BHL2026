package pl.cherryjuice.otc.protocol

import pl.cherryjuice.otc.protocol.ProtocolSchema.Type

data class KeyProof(val spki: Bytes, val chain: List<Bytes>, val challenge: Bytes) {
    fun toCbor(limits: ProtocolSchema.Limits = ProtocolSchema.Limits()) =
        ProtocolSchema.validate(Type.KEY_PROOF,record(Cbor.Bstr(spki),Cbor.Arr(chain.map { Cbor.Bstr(it) }),
            Cbor.Bstr(challenge)),limits)
    companion object {
        fun fromCbor(value: Cbor,limits: ProtocolSchema.Limits=ProtocolSchema.Limits()): KeyProof {
            val f=ProtocolSchema.validate(Type.KEY_PROOF,value,limits).values
            return KeyProof((f.getValue(uint(0)) as Cbor.Bstr).value,
                (f.getValue(uint(1)) as Cbor.Arr).values.map { (it as Cbor.Bstr).value },
                (f.getValue(uint(2)) as Cbor.Bstr).value)
        }
    }
}

enum class MintKind(val wire: Int) { ISSUE(1), REFRESH(2) }

class MintBody(val networkId: Bytes, val issuerId: Bytes, val serial: Bytes, val kind: MintKind,
               val refreshedCoinId: Bytes, val policyHash: Bytes, outputs: List<Output>) {
    val outputs = outputs.toList()
    fun toCbor(limits: ProtocolSchema.Limits=ProtocolSchema.Limits()) =
        ProtocolSchema.validate(Type.MINT_BODY,record(uint(1),Cbor.Bstr(networkId),Cbor.Text("OTC-TEST"),
            Cbor.Bstr(issuerId),Cbor.Bstr(serial),uint(kind.wire),Cbor.Bstr(refreshedCoinId),Cbor.Bstr(policyHash),
            Cbor.Arr(outputs.map { it.toCbor() })),limits)
    companion object {
        fun fromCbor(value: Cbor,limits: ProtocolSchema.Limits=ProtocolSchema.Limits()): MintBody {
            val f=ProtocolSchema.validate(Type.MINT_BODY,value,limits).values
            fun id(i:Int)=(f.getValue(uint(i)) as Cbor.Bstr).value
            return MintBody(id(1),id(3),id(4),MintKind.entries.single { it.wire.toULong()==(f.getValue(uint(5)) as Cbor.UInt).value },
                id(6),id(7),(f.getValue(uint(8)) as Cbor.Arr).values.map(Output::fromCbor))
        }
    }
}

data class Mint(val body: MintBody, val signature: Bytes) {
    fun toCbor(limits: ProtocolSchema.Limits=ProtocolSchema.Limits()) =
        ProtocolSchema.validate(Type.MINT,record(body.toCbor(limits),Cbor.Bstr(signature)),limits)
    companion object {
        fun fromCbor(value: Cbor,limits: ProtocolSchema.Limits=ProtocolSchema.Limits()): Mint {
            val f=ProtocolSchema.validate(Type.MINT,value,limits).values
            return Mint(MintBody.fromCbor(f.getValue(uint(0)),limits),(f.getValue(uint(1)) as Cbor.Bstr).value)
        }
    }
}

data class OfferBody(val networkId: Bytes, val sessionId: Bytes, val amount: ULong,
                     val offerNonce: Bytes, val ownerSpki: Bytes, val ownerProofId: Bytes,
                     val receiverWalletId: Bytes) {
    fun toCbor() = ProtocolSchema.validate(Type.OFFER_BODY,record(uint(1),Cbor.Bstr(networkId),Cbor.Bstr(sessionId),
        Cbor.UInt(amount),Cbor.Bstr(offerNonce),Cbor.Bstr(ownerSpki),Cbor.Bstr(ownerProofId),Cbor.Bstr(receiverWalletId)))
}
