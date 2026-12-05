package pl.cherryjuice.otc.payment

import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.flow.first
import pl.cherryjuice.otc.crypto.Ecdsa
import pl.cherryjuice.otc.issuer.WalletCertificates
import pl.cherryjuice.otc.proof.*
import pl.cherryjuice.otc.protocol.*
import pl.cherryjuice.otc.transport.TransportSession
import pl.cherryjuice.otc.wallet.*

internal class AuthenticatedSession private constructor(
    private val transport:TransportSession, val runtime:WalletRuntime,
    val payer:Boolean, val peerCert:Cbor.Dict,val context:Cbor.Dict,val id:Bytes,
    val peerId:Bytes,private val sign:(ByteArray)->ByteArray
) {
    val payerId get()=if(payer)runtime.identity.walletId else peerId
    val receiverId get()=if(payer)peerId else runtime.identity.walletId
    val peerName get()=peerCert[4].textValue()
    val policy get()=ProofPolicy.from(runtime.trust.current().snapshot.currentSignedPolicy[0].dict())
    fun signed(message:ByteArray)=sign(message)
    fun verifyPeer(message:ByteArray,signature:Bytes) {
        require(Ecdsa.verify(peerCert[2].bytesValue().copy(),message,signature.copy()))
    }
    fun challenge(receiver:Boolean):Bytes {
        // Explicit v1 choice: receiver role 1/slot 0, change role 2/slot 1.
        val msg=Cbor.Arr(listOf(Cbor.Text("OTC/KEY/v1"),b(runtime.config.networkId),b(id),
            uint(if(receiver)1 else 2),context[0],context[1],uint(if(receiver)0 else 1)))
        return Bytes.of(Ecdsa.sha256(CborCodec.encode(msg)))
    }
    suspend fun send(type:Message,vararg fields:Cbor) {
        val raw=Frames.encode(type,*fields)
        if(!type.control) require(raw.size<=policy.maxBundleBytes)
        transport.send(raw)
    }
    suspend fun receive():Pair<Frame,Int> {
        val raw=withTimeout(120_000) { transport.incoming().first() }
        val frame=Frames.decode(raw,policy.maxBundleBytes)
        if(frame.type==Message.ERROR) error("Peer rejected payment")
        return frame to raw.size
    }
    suspend fun expect(type:Message):List<Cbor> {
        val (frame,_)=receive()
        require(frame.type==type) { "Unexpected protocol message" }
        return frame.fields
    }

    companion object {
        suspend fun open(transport:TransportSession,runtime:WalletRuntime,payer:Boolean,profile:Int,
                         sign:(ByteArray)->ByteArray):AuthenticatedSession {
            val current=runtime.trust.current()
            val nonce=ProtocolIds.nonce()
            val hello=Frames.encode(Message.HELLO,uint(1),uint(profile),b(nonce),
                Cbor.UInt(current.snapshot.version),runtime.identity.cert)
            suspend fun exchange(raw:ByteArray,type:Message):List<Cbor> {
                suspend fun read():List<Cbor> {
                    val f=Frames.decode(withTimeout(60_000){transport.incoming().first()},current.maxTrustBytes)
                    require(f.type==type);return f.fields
                }
                return if(payer) { transport.send(raw); read() }
                else { val x=read();transport.send(raw);x }
            }
            val peer=exchange(hello,Message.HELLO)
            require(peer[0].uintValue()==1uL && peer[1].uintValue() in setOf(1uL,2uL))
            val peerNonce=peer[2].bytesValue();require(peerNonce.size==32 && peerNonce!=nonce)
            val peerVersion=peer[3].uintValue();require(peerVersion>0uL)
            val cert=peer[4].dict()
            val peerId=WalletCertificates.verify(cert,runtime.config.networkId,runtime.config.issuerSpki)
            require(peerId!=runtime.identity.walletId)
            val a=if(payer)nonce else peerNonce;val z=if(payer)peerNonce else nonce
            val endpointA=if(payer)transport.localEndpointId else transport.peerEndpointId
            val endpointB=if(payer)transport.peerEndpointId else transport.localEndpointId
            val ctx=record(b(a),b(z),Cbor.Text(transport.authToken),Cbor.Text(endpointA),Cbor.Text(endpointB))
            val sid=ProtocolIds.sessionId(a,z,transport.authToken,endpointA,endpointB)
            val s=AuthenticatedSession(transport,runtime,payer,cert,ctx,sid,peerId,sign)
            fun auth(role:ULong)=ProtocolIds.sessionAuthMessage(runtime.config.networkId,sid,s.payerId,s.receiverId,role)
            val role=if(payer)1uL else 2uL
            val other=exchange(Frames.encode(Message.AUTH,bytes(sign(auth(role)))),Message.AUTH)
            s.verifyPeer(auth(if(payer)2uL else 1uL),other[0].bytesValue())
            if(current.snapshot.version>peerVersion) {
                transport.send(Frames.encode(Message.TRUST,b(current.encoded)))
                val ack=Frames.decode(withTimeout(60_000){transport.incoming().first()},current.maxTrustBytes)
                require(ack.type==Message.TRUST_ACK && ack.fields[0].uintValue()==current.snapshot.version)
            } else if(current.snapshot.version<peerVersion) {
                val raw=withTimeout(60_000){transport.incoming().first()}
                val frame=Frames.decode(raw,current.maxTrustBytes+64)
                require(frame.type==Message.TRUST)
                runtime.trust.accept(frame.fields[0].bytesValue().copy())
                require(runtime.trust.current().snapshot.version==peerVersion)
                transport.send(Frames.encode(Message.TRUST_ACK,Cbor.UInt(peerVersion)))
            }
            // Both parties have finished the trust exchange before payment messages.
            return s
        }
    }
}
