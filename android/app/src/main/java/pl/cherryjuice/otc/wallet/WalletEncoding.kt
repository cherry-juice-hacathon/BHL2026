package pl.cherryjuice.otc.wallet

import pl.cherryjuice.otc.proof.*
import pl.cherryjuice.otc.protocol.*
import pl.cherryjuice.otc.protocol.ProtocolSchema.Type

internal val structuralLimits=ProtocolSchema.Limits(1024,4096,32)
// SQLite CursorWindow safety ceiling. Initial MVP policy is 256 KiB; larger policies
// need chunked storage before they can be used by this repository.
internal const val STORAGE_MAX_BYTES=1024*1024
internal val storageLimits=CborLimits(maxBytes=STORAGE_MAX_BYTES)
internal fun encode(v:Cbor)=CborCodec.encode(v,storageLimits)
internal fun decode(b:ByteArray)=CborCodec.decode(b,storageLimits).dict()
internal fun b(v:Bytes)=Cbor.Bstr(v)
internal fun expectedBytes(e:ExpectedPayment):ByteArray=encode(record(
    b(e.peerWalletId),b(e.receiverWalletId),e.localOfferBody,e.originalSession,
    b(e.receiverChallenge),b(e.changeChallenge?:Bytes.of(ByteArray(0)))))
internal fun expectedFrom(data:ByteArray):ExpectedPayment {
    val r=decode(data)
    return ExpectedPayment(r[0].bytesValue(),r[1].bytesValue(),r[2].dict(),r[3].dict(),
        r[4].bytesValue(),r[5].bytesValue().takeIf { it.size!=0 })
}
internal fun sessionId(e:ExpectedPayment):Bytes {
    val c=e.originalSession
    return ProtocolIds.sessionId(c[0].bytesValue(),c[1].bytesValue(),c[2].textValue(),c[3].textValue(),c[4].textValue())
}
internal fun txBody(data:ByteArray)=TxBody.fromCbor(ProtocolSchema.decode(Type.TX_BODY,data,structuralLimits,storageLimits),structuralLimits)
internal fun tx(data:ByteArray)=Transaction.fromCbor(ProtocolSchema.decode(Type.TRANSACTION,data,structuralLimits,storageLimits),structuralLimits)
internal fun historyWithTransaction(bundle:ByteArray, signed:ByteArray):ByteArray {
    val graph=ProtocolSchema.decode(Type.PROOF_BUNDLE,bundle,structuralLimits,storageLimits)
    val transaction=tx(signed)
    val key=b(ProtocolIds.txId(transaction.body,structuralLimits))
    val table=graph[1].dict().values
    require(key !in table)
    return ProtocolSchema.encode(Type.PROOF_BUNDLE,Cbor.Dict(graph.values+
        (uint(1) to Cbor.Dict(table+(key to transaction.toCbor(structuralLimits))))),structuralLimits,storageLimits)
}

/** Exact maximum sum of the three canonical FINAL components; envelope framing is extra.
 * Signature bytes are placeholders used only for size estimation, never transmitted.
 */
internal fun minimumFinalBytes(bundle:ByteArray,body:TxBody,e:ExpectedPayment):Long {
    val dummy=Bytes.of(ByteArray(72))
    val transaction=encode(Transaction(body,body.inputs.map { Witness(it,dummy) }).toCbor(structuralLimits))
    val id=ProtocolIds.txId(body,structuralLimits)
    val ready=encode(record(record(uint(1),b(body.networkId),e.originalSession,b(id),b(ProtocolIds.coinId(id,0uL)),
        b(body.offerId),b(e.peerWalletId),b(e.receiverWalletId)),b(dummy)))
    return bundle.size.toLong()+transaction.size+ready.size
}
