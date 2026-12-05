package pl.cherryjuice.otc.protocol

import pl.cherryjuice.otc.protocol.ProtocolSchema.Type

/** Immutable protocol values for the wallet-facing payment path. No validity claim. */
data class Output(val amount: ULong, val ownerSpki: Bytes, val attestationHash: Bytes, val ownerWalletId: Bytes) {
    fun toCbor(): Cbor.Dict = ProtocolSchema.validate(Type.OUTPUT,
        record(Cbor.UInt(amount), Cbor.Bstr(ownerSpki), Cbor.Bstr(attestationHash), Cbor.Bstr(ownerWalletId)))
    companion object {
        fun fromCbor(value: Cbor): Output {
            val f=ProtocolSchema.validate(Type.OUTPUT,value).values
            return Output((f.getValue(uint(0)) as Cbor.UInt).value,
                (f.getValue(uint(1)) as Cbor.Bstr).value, (f.getValue(uint(2)) as Cbor.Bstr).value,
                (f.getValue(uint(3)) as Cbor.Bstr).value)
        }
    }
}

class TxBody(val networkId: Bytes, val offerId: Bytes, val nonce: Bytes, val policyHash: Bytes,
             inputs: List<Bytes>, outputs: List<Output>) {
    val inputs = inputs.toList()
    val outputs = outputs.toList()
    fun toCbor(limits: ProtocolSchema.Limits = ProtocolSchema.Limits()): Cbor.Dict =
        ProtocolSchema.validate(Type.TX_BODY,record(uint(1),Cbor.Bstr(networkId),Cbor.Text("OTC-TEST"),
            Cbor.Bstr(offerId),Cbor.Bstr(nonce),Cbor.Bstr(policyHash),Cbor.Arr(inputs.map { Cbor.Bstr(it) }),
            Cbor.Arr(outputs.map { it.toCbor() })),limits)
    companion object {
        fun fromCbor(value: Cbor, limits: ProtocolSchema.Limits = ProtocolSchema.Limits()): TxBody {
            val f=ProtocolSchema.validate(Type.TX_BODY,value,limits).values
            fun id(i: Int)=(f.getValue(uint(i)) as Cbor.Bstr).value
            return TxBody(id(1),id(3),id(4),id(5),(f.getValue(uint(6)) as Cbor.Arr).values.map { (it as Cbor.Bstr).value },
                (f.getValue(uint(7)) as Cbor.Arr).values.map(Output::fromCbor))
        }
    }
}

data class Witness(val coinId: Bytes, val signature: Bytes) {
    fun toCbor() = record(Cbor.Bstr(coinId),Cbor.Bstr(signature))
}
class Transaction(val body: TxBody, witnesses: List<Witness>) {
    val witnesses = witnesses.toList()
    fun toCbor(limits: ProtocolSchema.Limits = ProtocolSchema.Limits()) =
        ProtocolSchema.validate(Type.TRANSACTION,record(body.toCbor(limits),Cbor.Arr(witnesses.map { it.toCbor() })),limits)
    companion object {
        fun fromCbor(value: Cbor, limits: ProtocolSchema.Limits = ProtocolSchema.Limits()): Transaction {
            val f=ProtocolSchema.validate(Type.TRANSACTION,value,limits).values
            return Transaction(TxBody.fromCbor(f.getValue(uint(0)),limits),
                (f.getValue(uint(1)) as Cbor.Arr).values.map {
                    val w=(it as Cbor.Dict).values
                    Witness((w.getValue(uint(0)) as Cbor.Bstr).value,(w.getValue(uint(1)) as Cbor.Bstr).value)
                })
        }
    }
}

data class Coin(val originId: Bytes, val outputIndex: ULong, val output: Output) {
    val coinId get() = ProtocolIds.coinId(originId, outputIndex)
    fun toCbor() = record(Cbor.Bstr(coinId),Cbor.Bstr(originId),Cbor.UInt(outputIndex),output.toCbor())
}
