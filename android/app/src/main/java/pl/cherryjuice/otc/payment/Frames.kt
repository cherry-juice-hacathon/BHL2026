package pl.cherryjuice.otc.payment

import pl.cherryjuice.otc.proof.*
import pl.cherryjuice.otc.protocol.*
import pl.cherryjuice.otc.wallet.*

/** Versioned local wire convention for §15; to be shared with other implementations. */
internal enum class Message(val wire:Int,val fields:Int,val control:Boolean=true) {
    HELLO(1,5), AUTH(2,1), TRUST(3,1,false), OFFER(4,2,false), PREPARE(5,2,false),
    READY(6,1), PAYMENT(7,1,false), ACK(8,3), RESUME(9,2), NEED_PACKAGE(10,2),
    REPLAY(11,3,false), ERROR(12,1), START(13,0), TRUST_ACK(14,1)
}
internal data class Frame(val type:Message,val fields:List<Cbor>)
internal object Frames {
    const val CONTROL=16*1024
    fun encode(type:Message,vararg fields:Cbor):ByteArray {
        require(fields.size==type.fields)
        return CborCodec.encode(record(uint(1),uint(type.wire),Cbor.Arr(fields.toList())),
            CborLimits(maxBytes=if(type.control) CONTROL else STORAGE_MAX_BYTES))
    }
    fun decode(raw:ByteArray,maxBytes:Int):Frame {
        require(raw.size<=maxOf(CONTROL,maxBytes))
        val root=CborCodec.decode(raw,CborLimits(maxBytes=maxOf(CONTROL,maxBytes))).dict()
        require(root.values.keys==setOf(uint(0),uint(1),uint(2)) && root[0].uintValue()==1uL)
        val type=Message.entries.single { it.wire.toULong()==root[1].uintValue() }
        val fields=root[2].array()
        require(fields.size==type.fields && raw.size<=if(type.control) CONTROL else maxBytes)
        return Frame(type,fields)
    }
    fun finalBound(bundle:ByteArray,body:TxBody,e:ExpectedPayment):Int {
        val dummy=Bytes.of(ByteArray(72))
        val tx=pl.cherryjuice.otc.wallet.encode(Transaction(body,body.inputs.map { Witness(it,dummy) }).toCbor(structuralLimits))
        val id=ProtocolIds.txId(body,structuralLimits)
        val ready=pl.cherryjuice.otc.wallet.encode(record(record(uint(1),b(body.networkId),e.originalSession,b(id),
            b(ProtocolIds.coinId(id,0uL)),b(body.offerId),b(e.peerWalletId),b(e.receiverWalletId)),b(dummy)))
        return encode(Message.REPLAY,bytes(bundle),bytes(tx),bytes(ready)).size
    }
}
