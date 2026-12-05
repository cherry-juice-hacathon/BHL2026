package pl.cherryjuice.otc.wallet

import pl.cherryjuice.otc.protocol.*

enum class OnlineKind { REDEEM, REFRESH }
data class OnlineIntent(val id:Bytes,val coinId:Bytes,val kind:OnlineKind,val body:Bytes,
                        val targetAlias:String?,val targetBundle:Bytes?,val signature:Bytes?,val state:String) {
    fun message():ByteArray=if(kind==OnlineKind.REDEEM) ProtocolIds.redeemMessage(id,coinId)
        else ProtocolIds.refreshMessage(id,coinId)
    fun signedRequest():Cbor.Dict=record(decode(body.copy()),b(requireNotNull(signature)))
}
