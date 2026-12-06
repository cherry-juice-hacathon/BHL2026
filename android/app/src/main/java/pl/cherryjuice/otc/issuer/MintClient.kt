package pl.cherryjuice.otc.issuer

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import pl.cherryjuice.otc.attestation.AttestationVerifier
import pl.cherryjuice.otc.crypto.*
import pl.cherryjuice.otc.payment.ProofBuilder
import pl.cherryjuice.otc.proof.*
import pl.cherryjuice.otc.protocol.*
import pl.cherryjuice.otc.wallet.*

/** Durable, exact-request retry for a sandbox-funded issuer ISSUE operation. */
class MintClient(private val context:Context,private val setup:LocalSetup,private val runtime:WalletRuntime) {
    private fun sign(msg:ByteArray)=WalletKeyStore(context).sign(runtime.identity.alias,msg)
    suspend fun mint(amount:ULong,topupId:Bytes):Bytes=withContext(Dispatchers.IO) {
        val c=requireNotNull(setup.config());val client=IssuerHttpClient(c.url)
        val t=runtime.trust.current().snapshot;val pol=ProofPolicy.from(t.currentSignedPolicy[0].dict())
        require(topupId.size==32 && amount in 1uL..pol.maxOutput && runtime.identity.walletId !in t.revokedWallets)
        suspend fun fresh():Pair<String,ByteArray> {
            val requestId=ProtocolIds.nonce()
            val challengeBody=record(b(c.networkId),b(runtime.identity.walletId),b(requestId),Cbor.UInt(amount),b(topupId))
            val challengeMsg=domain("OTC/MINT-CHALLENGE/v1",challengeBody)
            val reply=decode(client.mintChallenge(record(challengeBody,bytes(sign(challengeMsg)),runtime.identity.cert)))
            require(reply.values.keys==setOf(uint(0),uint(1)) && reply[0].bytesValue()==requestId)
            val challenge=reply[1].bytesValue();require(challenge.size==32)
            val key=KeystoreManager(context,AttestationVerifier(t.attestationPolicy)).generateCoinKey(challenge.copy(),c.profile)
            val builder=ProofBuilder()
            val out=builder.output(key,runtime.identity,c.networkId,amount,::sign)
            builder.policy(t.currentSignedPolicy)
            val body=record(b(c.networkId),b(runtime.identity.walletId),b(requestId),Cbor.UInt(amount),
                b(challenge),out.toCbor(),bytes(builder.build()),runtime.identity.cert)
            val req=encode(record(body,bytes(sign(domain("OTC/MINT-REQUEST/v1",body)))))
            setup.persistMint(key.alias,req)
            return key.alias to req
        }
        val (pending,rawReply)=submitMintWithRecovery(
            existing=setup.pendingMint(),
            fresh=::fresh,
            discard={ setup.clearMint() },
            submit={ (_,request) ->
                require(decode(request)[0].dict()[3].uintValue()==amount) { "Ponów zasilenie na tę samą oczekującą kwotę." }
                client.mint(decode(request))
            }
        )
        val (alias,request)=pending
        val body=decode(request)[0].dict()
        val reply=decode(rawReply)
        require(reply.values.keys==setOf(uint(0),uint(1)))
        val coinId=reply[0].bytesValue();val bundle=reply[1].bytesValue().copy()
        val verified=runtime.verifier.validateHistory(bundle,runtime.trust.current().snapshot)
        val coin=verified.coins.getValue(coinId)
        require(coin.output==Output.fromCbor(body[5]) && coin.output.amount==amount)
        runtime.wallet.importMint(bundle,coinId,alias)
        setup.clearMint()
        coinId
    }
    private fun domain(name:String,body:Cbor)=CborCodec.encode(Cbor.Arr(listOf(Cbor.Text(name),body)))
}
