package pl.cherryjuice.otc.issuer

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import pl.cherryjuice.otc.protocol.*
import java.net.HttpURLConnection
import java.net.URI
import javax.net.ssl.HttpsURLConnection

/**
 * Proposed CBOR HTTP contract; no backend routes currently exist.
 * HTTPS only, bounded response, no redirects, no secrets/logging.
 */
class IssuerHttpClient(base:String) {
    private val uri=URI(base.trimEnd('/')+"/")
    init { require(uri.scheme=="https" && uri.host!=null && uri.userInfo==null && uri.query==null && uri.fragment==null) }
    private suspend fun call(path:String,body:ByteArray):ByteArray=withContext(Dispatchers.IO) {
        require(body.size<=1024*1024)
        val url=uri.resolve(path).toURL()
        val c=url.openConnection() as HttpsURLConnection
        try {
            c.requestMethod="POST"; c.instanceFollowRedirects=false
            c.connectTimeout=10000;c.readTimeout=20000;c.doOutput=true
            c.setRequestProperty("Content-Type","application/cbor")
            c.setRequestProperty("Accept","application/cbor")
            c.setFixedLengthStreamingMode(body.size)
            c.outputStream.use { it.write(body) }
            require(c.responseCode in 200..299) { "Issuer HTTP "+c.responseCode }
            val result=c.inputStream.use { input ->
                val out=java.io.ByteArrayOutputStream(); val buf=ByteArray(8192)
                while(true) { val n=input.read(buf);if(n<0)break;require(n<=1024*1024-out.size());out.write(buf,0,n) }
                out.toByteArray()
            }
            require(result.isNotEmpty())
            result
        } finally { c.disconnect() }
    }
    suspend fun registrationChallenge(request:Cbor.Dict):ByteArray=call("v1/wallet/challenge",CborCodec.encode(request))
    suspend fun register(request:Cbor.Dict):ByteArray=call("v1/wallet/register",CborCodec.encode(request))
    suspend fun mintChallenge(request:Cbor.Dict):ByteArray=call("v1/mint/challenge",CborCodec.encode(request))
    suspend fun mint(request:Cbor.Dict):ByteArray=call("v1/mint",CborCodec.encode(request))
    suspend fun trust(request:Cbor.Dict):ByteArray=call("v1/trust",CborCodec.encode(request))
    suspend fun settlementChunk(request:ByteArray):ByteArray=call("v1/settlement/chunk",request)
    suspend fun settlementResult(request:ByteArray):ByteArray=call("v1/settlement/result",request)
}
