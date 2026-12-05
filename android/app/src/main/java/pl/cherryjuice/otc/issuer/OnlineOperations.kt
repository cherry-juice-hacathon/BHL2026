package pl.cherryjuice.otc.issuer

import android.app.Activity
import android.content.Context
import kotlinx.coroutines.*
import pl.cherryjuice.otc.attestation.*
import pl.cherryjuice.otc.crypto.*
import pl.cherryjuice.otc.payment.*
import pl.cherryjuice.otc.proof.*
import pl.cherryjuice.otc.protocol.*
import pl.cherryjuice.otc.wallet.*
import kotlin.coroutines.resume

/** Explicit online test-only operations. Signing is journaled before user authentication. */
class OnlineOperations(private val context:Context,private val runtime:WalletRuntime,private val profile:HardwareProfile) {
    private val wallet get()=runtime.wallet
    private fun keys()=KeystoreManager(context,AttestationVerifier(runtime.trust.current().snapshot.attestationPolicy))
    private fun sign(message:ByteArray)=WalletKeyStore(context).sign(runtime.identity.alias,message)
    suspend fun prepare(kind:OnlineKind,coinId:Bytes):OnlineIntent=withContext(Dispatchers.IO) {
        val coin=wallet.listCoins().single{it.coin.coinId==coinId && it.state==CoinState.AVAILABLE}
        val nonce=ProtocolIds.nonce()
        if(kind==OnlineKind.REDEEM) {
            val body=record(uint(1),b(runtime.config.networkId),b(coinId),b(runtime.identity.walletId),b(nonce))
            wallet.prepareOnline(kind,encode(body))
        } else {
            val challenge=Ecdsa.sha256(CborCodec.encode(Cbor.Arr(listOf(Cbor.Text("OTC/REFRESH-KEY/v1"),
                b(runtime.config.networkId),b(coinId),b(nonce)))))
            val key=keys().generateCoinKey(challenge,profile)
            val builder=ProofBuilder()
            val out=builder.output(key,runtime.identity,runtime.config.networkId,coin.coin.output.amount,::sign)
            builder.policy(runtime.trust.current().snapshot.currentSignedPolicy)
            val fragment=builder.build();val graph=decode(fragment)
            val proof=graph[3].dict().values.getValue(b(out.attestationHash))
            val binding=graph[5].dict().values.getValue(b(out.attestationHash))
            val body=record(uint(1),b(runtime.config.networkId),b(coinId),b(out.ownerSpki),proof,binding,b(nonce))
            wallet.prepareOnline(kind,encode(body),key.alias,fragment)
        }
    }
    suspend fun authorize(activity:Activity,intent:OnlineIntent):Boolean=withContext(Dispatchers.IO) {
        val manager=keys()
        val ticket=wallet.beginOnlineSigning(intent.id)
        try {
            val amount=wallet.listCoins().single{it.coin.coinId==intent.coinId}.coin.output.amount
            val label=(if(intent.kind==OnlineKind.REDEEM)"Wykup " else "Odświeżenie ")+PaymentEngine.formatAmount(amount)+" OTC-TEST"
            val result=withContext(Dispatchers.Main) {
                suspendCancellableCoroutine<CoinSignResult> { c ->
                    val signer=CoinSigner(manager)
                    val callback:(CoinSignResult)->Unit={if(c.isActive)c.resume(it)}
                    val signal=if(intent.kind==OnlineKind.REDEEM) signer.signRedeem(activity,ticket.alias,intent.id,intent.coinId,label,callback)
                        else signer.signRefresh(activity,ticket.alias,intent.id,intent.coinId,label,callback)
                    c.invokeOnCancellation { signal.cancel() }
                }
            }
            when(result) {
                is CoinSignResult.Signed->{withContext(NonCancellable){wallet.saveOnlineSignature(ticket,result.signature)};true}
                is CoinSignResult.Uncertain->{wallet.failOnlineSigning(ticket,false);false}
                CoinSignResult.Lost->{wallet.failOnlineSigning(ticket,true);false}
            }
        } catch(e:Exception) {
            withContext(NonCancellable){runCatching{wallet.failOnlineSigning(ticket,false)}}
            throw e
        }
    }
}
