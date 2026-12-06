package pl.cherryjuice.otc.issuer

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import pl.cherryjuice.otc.crypto.Ecdsa
import pl.cherryjuice.otc.crypto.WalletKeyStore
import pl.cherryjuice.otc.payment.ProofBuilder
import pl.cherryjuice.otc.proof.*
import pl.cherryjuice.otc.protocol.*
import pl.cherryjuice.otc.wallet.*
import java.io.File

/**
 * Builds a signed report and saves exact bytes before uploading. The issuer chunk/result contract is provisional.
 * Only a pinned-issuer-signed result may finalize a local operation.
 */
class SettlementClient(context:Context,private val runtime:WalletRuntime,private val client:IssuerHttpClient) {
    private val keys=WalletKeyStore(context)
    private val file=android.util.AtomicFile(File(context.filesDir,"otc-report-"+runtime.identity.walletId.hex()))
    fun hasPendingReport():Boolean = file.baseFile.exists() ||
        File(file.baseFile.path+".bak").exists()

    suspend fun upload():Bytes=withContext(Dispatchers.IO) {
        val existing=try { file.readFully() } catch(_:java.io.FileNotFoundException) { null }
        val data=existing ?: run {
            val builder=ProofBuilder()
            runtime.wallet.settlementProofs().forEach { builder.merge(it) }
            val pending=runtime.wallet.onlineIntents().filter{it.state=="SIGNED_PENDING"}
            pending.mapNotNull{it.targetBundle}.forEach{builder.merge(it.copy())}
            builder.cert(runtime.identity)
            val t=runtime.trust.current().snapshot
            builder.policy(t.currentSignedPolicy)
            val bundle=decode(builder.build())
            val report=record(uint(1),b(runtime.config.networkId),runtime.identity.cert,bundle,
                Cbor.Arr(pending.filter{it.kind==OnlineKind.REDEEM}.map{it.signedRequest()}),
                Cbor.Arr(pending.filter{it.kind==OnlineKind.REFRESH}.map{it.signedRequest()}),Cbor.UInt(t.version))
            val msg=ProtocolIds.settlementMessage(report,structuralLimits,storageLimits)
            val signed=encode(record(report,bytes(keys.sign(runtime.identity.alias,msg))))
            val stream=file.startWrite()
            try { stream.write(signed);file.finishWrite(stream) } catch(e:Exception) {file.failWrite(stream);throw e}
            signed
        }
        val id=Bytes.of(Ecdsa.sha256(data))
        val count=(data.size+32767)/32768
        for(index in 0 until count) {
            val chunk=data.copyOfRange(index*32768,minOf(data.size,(index+1)*32768))
            val req=encode(record(b(id),uint(index),uint(count),bytes(chunk)))
            val reply=decode(client.settlementChunk(req))
            require(reply.values.keys==setOf(uint(0),uint(1)) && reply[0].bytesValue()==id && reply[1].uintValue()==index.toULong())
        }
        val query=record(uint(1),b(runtime.config.networkId),b(runtime.identity.walletId),b(id))
        val msg=CborCodec.encode(Cbor.Arr(listOf(Cbor.Text("OTC/SETTLEMENT-QUERY/v1"),query)))
        val response=client.settlementResult(encode(record(query,bytes(keys.sign(runtime.identity.alias,msg)),runtime.identity.cert)))
        val result=decode(response)
        require(result.values.keys==setOf(uint(0),uint(1)))
        val body=result[0].dict()
        require(body.values.keys==(0..5).map(::uint).toSet())
        require(body[0].uintValue()==1uL && body[1].bytesValue()==runtime.config.networkId &&
            body[2].bytesValue()==runtime.identity.walletId && body[3].bytesValue()==id)
        val signedMsg= CborCodec.encode(Cbor.Arr(listOf(Cbor.Text("OTC/SETTLEMENT-RESULT/v1"),body)),storageLimits)
        require(Ecdsa.verify(runtime.config.issuerSpki.copy(),signedMsg,result[1].bytesValue().copy()))
        val report=decode(data)[0].dict()
        val expected=linkedMapOf<Bytes,Pair<OnlineKind,Bytes>>()
        report[4].array().forEach { val rb=it.dict()[0].dict();expected[ProtocolIds.redeemId(rb)]=OnlineKind.REDEEM to rb[2].bytesValue() }
        report[5].array().forEach { val rb=it.dict()[0].dict();expected[ProtocolIds.refreshId(rb,structuralLimits)]=OnlineKind.REFRESH to rb[2].bytesValue() }
        val entries=body[4].array().map { it.dict() }
        require(entries.size==expected.size && entries.map{it[0].bytesValue()}.toSet()==expected.keys)
        entries.forEach { entry ->
            require(entry.values.keys==(0..4).map(::uint).toSet())
            val key=entry[0].bytesValue(); val (kind,coin)=expected.getValue(key)
            require(entry[1].uintValue()==if(kind==OnlineKind.REDEEM)1uL else 2uL)
            require(entry[2].bytesValue()==coin && entry[3].uintValue() in setOf(1uL,2uL))
        }
        val trustBytes=body[5].bytesValue().copy()
        if(trustBytes.isNotEmpty()) {
            val current=runtime.trust.current()
            val candidate=TrustVerifier(runtime.config).verify(trustBytes,current.maxTrustBytes)
            if(candidate.snapshot.version>=current.snapshot.version)runtime.trust.accept(trustBytes)
            // Old signed results cannot roll back current trust; process against latest policy.
        }
        entries.forEach { entry ->
            val key=entry[0].bytesValue();val (kind,coin)=expected.getValue(key)
            val blocked=entry[3].uintValue()==2uL
            val mint=entry[4].bytesValue().copy().takeIf{it.isNotEmpty()}
            runtime.wallet.applyOnlineResult(key,kind,coin,blocked,mint,response)
        }
        file.delete()
        id
    }
}
