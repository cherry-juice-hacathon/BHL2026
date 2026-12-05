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
 * Builds a signed report and saves exact bytes before uploading. The issuer chunk
 * contract is provisional; an authenticated settlement result is not yet specified.
 * Upload completion never changes balances or marks coins redeemed/settled.
 */
class SettlementClient(context:Context,private val runtime:WalletRuntime,private val client:IssuerHttpClient) {
    private val keys=WalletKeyStore(context)
    private val file=android.util.AtomicFile(File(context.filesDir,"otc-report-"+runtime.identity.walletId.hex()))
    suspend fun upload():Bytes=withContext(Dispatchers.IO) {
        val data=if(file.baseFile.exists())file.readFully() else {
            val builder=ProofBuilder()
            runtime.wallet.settlementProofs().forEach { builder.merge(it) }
            builder.cert(runtime.identity)
            val t=runtime.trust.current().snapshot
            builder.policy(t.currentSignedPolicy)
            val bundle=decode(builder.build())
            val report=record(uint(1),b(runtime.config.networkId),runtime.identity.cert,bundle,
                Cbor.Arr(emptyList()),Cbor.Arr(emptyList()),Cbor.UInt(t.version))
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
        // Keep the report until a signed, authenticated issuer result is implemented.
        id
    }
}
