package pl.cherryjuice.otc.issuer

import android.content.Context
import pl.cherryjuice.otc.crypto.WalletKeyStore
import pl.cherryjuice.otc.protocol.*
import pl.cherryjuice.otc.proof.*
import pl.cherryjuice.otc.wallet.WalletRuntime
import java.net.URI
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal data class PendingTopup(val id:Bytes,val amount:ULong)
internal enum class TopupState { CREATING, PENDING, WAITING_FOR_CONFIRMATION, COMPLETED, CANCELED, CONSUMED, REJECTED }
internal data class TopupStatus(val state:TopupState,val checkoutUrl:String?) {
    companion object {
        fun parse(raw:ByteArray,pending:PendingTopup):TopupStatus {
            val reply=CborCodec.decode(raw).dict()
            require(reply.values.keys==setOf(uint(0),uint(1),uint(2),uint(3)))
            require(reply[0].bytesValue()==pending.id && reply[1].uintValue()==pending.amount)
            val state=TopupState.valueOf(reply[2].textValue())
            val url=reply[3].textValue().takeIf { it.isNotEmpty() }?.also {
                require(it.length<=2048)
                val u=URI(it)
                require(u.scheme=="https" && u.host in setOf("secure.snd.payu.com","merch-prod.snd.payu.com") && u.userInfo==null && (u.port==-1||u.port==443))
                require(state==TopupState.PENDING||state==TopupState.WAITING_FOR_CONFIRMATION)
            }
            return TopupStatus(state,url)
        }
    }
}
/** The checkout redirect is not a payment confirmation. Only an authenticated issuer status authorizes mint. */
internal class PayuClient(private val context:Context,private val setup:LocalSetup,private val runtime:WalletRuntime) {
    private suspend fun call(pending:PendingTopup,create:Boolean):TopupStatus=withContext(Dispatchers.IO) {
        val c=requireNotNull(setup.config());val http=IssuerHttpClient(c.url)
        val fields=mutableListOf<Cbor>(Cbor.Bstr(c.networkId),Cbor.Bstr(runtime.identity.walletId),Cbor.Bstr(pending.id))
        if(create)fields.add(Cbor.UInt(pending.amount))
        val body=record(*fields.toTypedArray())
        val domain=if(create)"OTC/PAYU-CREATE/v1" else "OTC/PAYU-STATUS/v1"
        val signature=WalletKeyStore(context).sign(runtime.identity.alias,CborCodec.encode(Cbor.Arr(listOf(Cbor.Text(domain),body))))
        val request=record(body,bytes(signature),runtime.identity.cert)
        val response=if(create)http.topupCreate(request) else http.topupStatus(request)
        TopupStatus.parse(response,pending)
    }
    suspend fun create(pending:PendingTopup)=call(pending,true)
    suspend fun status(pending:PendingTopup)=call(pending,false)
}
