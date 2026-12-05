package pl.cherryjuice.otc.payment

import android.app.Activity
import android.content.Context
import kotlinx.coroutines.*
import pl.cherryjuice.otc.attestation.*
import pl.cherryjuice.otc.crypto.*
import pl.cherryjuice.otc.proof.*
import pl.cherryjuice.otc.protocol.*
import pl.cherryjuice.otc.transport.TransportSession
import pl.cherryjuice.otc.wallet.*
import kotlin.coroutines.resume

sealed interface PaymentOutcome {
    data class Delivered(val txId:Bytes):PaymentOutcome
    data class Pending(val txId:Bytes):PaymentOutcome
    data class Received(val coinId:Bytes):PaymentOutcome
    data object Cancelled:PaymentOutcome
}

/** One foreground operation; caller owns transport lifecycle and token confirmation. */
class PaymentEngine(private val context:Context,private val runtime:WalletRuntime,private val profile:HardwareProfile) {
    private val wallet get()=runtime.wallet
    private fun keys()=KeystoreManager(context,AttestationVerifier(runtime.trust.current().snapshot.attestationPolicy))
    private fun sign(message:ByteArray)=keys().signWalletMessage(runtime.identity.alias,message)
    private fun ensureActiveWallets(s:AuthenticatedSession) {
        val t=runtime.trust.current().snapshot
        require(s.payerId !in t.revokedWallets && s.receiverId !in t.revokedWallets)
    }
    private suspend fun signInput(activity:Activity,ticket:SigningTicket,label:String):CoinSignResult {
        val signer=CoinSigner(keys())
        return withContext(Dispatchers.Main) {
            suspendCancellableCoroutine { continuation ->
                val signal=signer.signSpend(activity,ticket.alias,ticket.txId.copy(),ticket.coinId.copy(),label) {
                    if(continuation.isActive) continuation.resume(it)
                }
                continuation.invokeOnCancellation { signal.cancel() }
            }
        }
    }

    suspend fun pay(activity:Activity,transport:TransportSession,
                    confirm:suspend (ULong,String)->Boolean):PaymentOutcome=
        payWithDetails(activity,transport) { amount,name,_ -> confirm(amount,name) }

    /** Display the exact change from the already selected inputs, without recomputing wallet state. */
    suspend fun payWithDetails(activity:Activity,transport:TransportSession,
                    confirm:suspend (ULong,String,ULong)->Boolean):PaymentOutcome=withContext(Dispatchers.IO) {
        val s=AuthenticatedSession.open(transport,runtime,true,profile.securityLevel,::sign)
        ensureActiveWallets(s)
        s.send(Message.START)
        val fields=s.expect(Message.OFFER)
        val ob=ProtocolSchema.validate(ProtocolSchema.Type.OFFER_BODY,fields[0])
        require(ob[1].bytesValue()==runtime.config.networkId && ob[2].bytesValue()==s.id &&
            ob[7].bytesValue()==s.peerId)
        val amount=ob[3].uintValue()
        val remoteBundle=fields[1].bytesValue().copy()
        val builder=ProofBuilder()
        builder.merge(remoteBundle)
        val selection=wallet.select(amount)?:error("Insufficient available funds")
        selection.inputs.forEach { builder.merge(requireNotNull(wallet.proofFor(it.coin.coinId))) }
        builder.cert(runtime.identity)
        builder.policy(runtime.trust.current().snapshot.currentSignedPolicy)
        val receiver=Output(amount,ob[5].bytesValue(),ob[6].bytesValue(),s.peerId)
        val change=if(selection.change>0uL) keys().generateCoinKey(s.challenge(false).copy(),profile) else null
        val outputs=listOf(receiver)+listOfNotNull(change?.let {
            builder.output(it,runtime.identity,runtime.config.networkId,selection.change,::sign)
        })
        val body=TxBody(runtime.config.networkId,ProtocolIds.offerId(ob),ProtocolIds.nonce(),s.policy.hash,
            selection.inputs.map { it.coin.coinId },outputs)
        val expected=ExpectedPayment(runtime.identity.walletId,s.peerId,ob,s.context,s.challenge(true),s.challenge(false))
        val bundle=builder.build();val bodyBytes=encode(body.toCbor(structuralLimits))
        runtime.verifier.prepare(bundle,bodyBytes,expected,runtime.trust.current().snapshot)
        val bound=Frames.finalBound(bundle,body,expected)
        require(bound<=s.policy.maxBundleBytes)
        if(!confirm(amount,s.peerName,selection.change)) return@withContext PaymentOutcome.Cancelled
        s.send(Message.PREPARE,bytes(bundle),bytes(bodyBytes))
        val ready=s.expect(Message.READY).single().bytesValue().copy()
        val txid=wallet.prepareOutgoing(bundle,bodyBytes,ready,expected,change?.alias,bound)
        for(input in body.inputs) {
            val ticket=wallet.beginSigning(txid,input)
            try {
                val label=formatAmount(amount)+" OTC-TEST · "+s.peerName
                when(val result=signInput(activity,ticket,label)) {
                    is CoinSignResult.Signed -> withContext(NonCancellable){wallet.saveSignature(ticket,result.signature)}
                    is CoinSignResult.Uncertain -> { wallet.signingFailed(ticket);return@withContext PaymentOutcome.Pending(txid) }
                    CoinSignResult.Lost -> { wallet.signingFailed(ticket,true);wallet.abandonLost(txid);return@withContext PaymentOutcome.Pending(txid) }
                }
            } catch(e:Exception) {
                // A failed persistence operation must leave the input locked; do not unlock.
                withContext(NonCancellable){runCatching { wallet.signingFailed(ticket) }}
                throw e
            }
        }
        val pending=wallet.commitSigned(txid)?:return@withContext PaymentOutcome.Pending(txid)
        try {
            s.send(Message.PAYMENT,b(pending.transaction))
            acceptAck(s,pending,s.expect(Message.ACK))
            PaymentOutcome.Delivered(txid)
        } catch(e:CancellationException) { throw e }
        catch(_:Exception) { PaymentOutcome.Pending(txid) }
    }

    /** Resume only the same durable intent, never a new transaction or an uncertain input. */
    suspend fun finishSigning(activity:Activity,plan:SigningPlan,
                              confirm:suspend(ULong,String)->Boolean):PaymentOutcome=withContext(Dispatchers.IO) {
        val current=wallet.resumableTransfers().single{it.txId==plan.txId}
        if(!confirm(current.amount,current.peerName))return@withContext PaymentOutcome.Cancelled
        for(input in current.remaining) {
            val ticket=wallet.beginSigning(current.txId,input)
            try {
                when(val result=signInput(activity,ticket,formatAmount(current.amount)+" OTC-TEST · "+current.peerName)) {
                    is CoinSignResult.Signed->withContext(NonCancellable){wallet.saveSignature(ticket,result.signature)}
                    is CoinSignResult.Uncertain->{wallet.signingFailed(ticket);return@withContext PaymentOutcome.Pending(current.txId)}
                    CoinSignResult.Lost->{wallet.signingFailed(ticket,true);wallet.abandonLost(current.txId);return@withContext PaymentOutcome.Pending(current.txId)}
                }
            } catch(e:Exception) {
                withContext(NonCancellable){runCatching{wallet.signingFailed(ticket)}}
                throw e
            }
        }
        wallet.commitSigned(current.txId)
        PaymentOutcome.Pending(current.txId)
    }

    suspend fun receive(transport:TransportSession,amount:ULong):PaymentOutcome=withContext(Dispatchers.IO) {
        val s=AuthenticatedSession.open(transport,runtime,false,profile.securityLevel,::sign)
        val (initial,_)=s.receive()
        if(initial.type==Message.RESUME) return@withContext resumeIncoming(s,initial.fields)
        require(initial.type==Message.START)
        ensureActiveWallets(s)
        require(amount in 1uL..s.policy.holdMax)
        val key=keys().generateCoinKey(s.challenge(true).copy(),profile)
        val builder=ProofBuilder()
        val out=builder.output(key,runtime.identity,runtime.config.networkId,amount,::sign)
        val ob=OfferBody(runtime.config.networkId,s.id,amount,ProtocolIds.nonce(),
            out.ownerSpki,out.attestationHash,runtime.identity.walletId).toCbor()
        builder.offer(ob,runtime.identity.cert,sign(ProtocolIds.offerMessage(ProtocolIds.offerId(ob))))
        builder.policy(runtime.trust.current().snapshot.currentSignedPolicy)
        val expected=ExpectedPayment(s.peerId,runtime.identity.walletId,ob,s.context,s.challenge(true),s.challenge(false))
        wallet.registerOffer(expected,key.alias)
        s.send(Message.OFFER,ob,bytes(builder.build()))
        val prep=s.expect(Message.PREPARE)
        val bundle=prep[0].bytesValue().copy();val bodyBytes=prep[1].bytesValue().copy()
        val body=txBody(bodyBytes)
        require(body.offerId==ProtocolIds.offerId(ob))
        val bound=Frames.finalBound(bundle,body,expected)
        val ready=wallet.prepareIncoming(bundle,bodyBytes,bound,300_000,::sign)
            ?:error("Preparation rejected")
        s.send(Message.READY,bytes(ready))
        val signed=s.expect(Message.PAYMENT).single().bytesValue().copy()
        require(encode(tx(signed).body.toCbor(structuralLimits)).contentEquals(bodyBytes))
        val size=Frames.encode(Message.REPLAY,bytes(bundle),bytes(signed),bytes(ready)).size
        val accepted=wallet.acceptIncoming(signed,s.peerId,s.id,size)
        val rec=(accepted as? ReceiveResult.Accepted)?.record?:error("Payment rejected")
        sendAck(s,rec)
        PaymentOutcome.Received(rec.coinId)
    }

    /** Explicit retry of a known incoming transfer; never accepts a different START or RESUME. */
    suspend fun receiveResume(transport:TransportSession,expectedTxId:Bytes):PaymentOutcome=withContext(Dispatchers.IO) {
        val s=AuthenticatedSession.open(transport,runtime,false,profile.securityLevel,::sign)
        val (initial,_)=s.receive()
        require(initial.type==Message.RESUME) { "Oczekiwano wznowienia wybranej płatności" }
        resumeIncoming(s,initial.fields,expectedTxId)
    }

    suspend fun retry(transport:TransportSession,pending:PendingDelivery):PaymentOutcome=withContext(Dispatchers.IO) {
        val s=AuthenticatedSession.open(transport,runtime,true,profile.securityLevel,::sign)
        require(s.peerId==pending.peer)
        val coin=ProtocolIds.coinId(pending.txId,0uL)
        val resume=record(uint(1),b(runtime.config.networkId),b(s.id),b(pending.originalSessionId),
            b(pending.txId),b(coin),b(runtime.identity.walletId),b(s.peerId))
        val msg=ProtocolIds.resumeMessage(runtime.config.networkId,s.id,pending.originalSessionId,
            pending.txId,coin,runtime.identity.walletId,s.peerId)
        s.send(Message.RESUME,resume,bytes(sign(msg)))
        val (reply,_)=s.receive()
        val ack=if(reply.type==Message.NEED_PACKAGE) {
            require(reply.fields[0].bytesValue()==pending.txId && reply.fields[1].bytesValue()==coin)
            s.send(Message.REPLAY,b(pending.ancestorBundle),b(pending.transaction),b(pending.readyReceipt))
            s.expect(Message.ACK)
        } else { require(reply.type==Message.ACK);reply.fields }
        acceptAck(s,pending,ack)
        PaymentOutcome.Delivered(pending.txId)
    }
    private suspend fun resumeIncoming(s:AuthenticatedSession,fields:List<Cbor>,expectedTxId:Bytes?=null):PaymentOutcome {
        val rb=ProtocolSchema.validate(ProtocolSchema.Type.RESUME_BODY,fields[0])
        require(rb[1].bytesValue()==runtime.config.networkId && rb[2].bytesValue()==s.id &&
            rb[6].bytesValue()==s.peerId && rb[7].bytesValue()==runtime.identity.walletId)
        val original=rb[3].bytesValue();val txid=rb[4].bytesValue();val coin=rb[5].bytesValue()
        require(expectedTxId==null || txid==expectedTxId) { "Inna płatność niż wybrana do wznowienia" }
        require(coin==ProtocolIds.coinId(txid,0uL))
        s.verifyPeer(ProtocolIds.resumeMessage(runtime.config.networkId,s.id,original,txid,coin,s.peerId,
            runtime.identity.walletId),fields[1].bytesValue())
        val old=wallet.acceptedForResume(txid,coin,s.peerId,original)
        if(old!=null) { sendAck(s,old);return PaymentOutcome.Received(coin) }
        s.send(Message.NEED_PACKAGE,b(txid),b(coin))
        val (frame,size)=s.receive();require(frame.type==Message.REPLAY)
        val bundle=frame.fields[0].bytesValue().copy()
        val signed=frame.fields[1].bytesValue().copy()
        val ready=frame.fields[2].bytesValue().copy()
        require(ProtocolIds.txId(tx(signed).body,structuralLimits)==txid)
        val result=wallet.acceptReplay(bundle,signed,ready,s.peerId,original,size)
        val accepted=(result as? ReceiveResult.Accepted)?.record?:error("Replay rejected")
        sendAck(s,accepted)
        return PaymentOutcome.Received(coin)
    }
    private suspend fun sendAck(s:AuthenticatedSession,rec:AcceptedPayment) {
        s.send(Message.ACK,b(rec.txId),b(rec.coinId),bytes(sign(ProtocolIds.ackMessage(s.id,rec.txId,rec.coinId))))
    }
    private fun acceptAck(s:AuthenticatedSession,pending:PendingDelivery,fields:List<Cbor>) {
        require(fields[0].bytesValue()==pending.txId && fields[1].bytesValue()==ProtocolIds.coinId(pending.txId,0uL))
        check(wallet.acknowledge(pending.txId,s.id,s.peerId,fields[2].bytesValue().copy()))
    }
    companion object {
        fun formatAmount(amount:ULong)= (amount/100uL).toString()+"."+(amount%100uL).toString().padStart(2,'0')
    }
}
