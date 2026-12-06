package pl.cherryjuice.otc.issuer

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.CancellationException
import pl.cherryjuice.otc.attestation.HardwareProfile
import pl.cherryjuice.otc.crypto.KeystoreManager
import pl.cherryjuice.otc.protocol.*
import pl.cherryjuice.otc.proof.*
import java.security.KeyPairGenerator
import java.security.spec.ECGenParameterSpec

/** Server verdict only. No wallet configuration, persisted identity or funded keys. */
internal object DeviceCompatibility {
    suspend fun check(context:Context):Boolean=withContext(Dispatchers.IO) {
        val cfg=IssuerDeployment.setup("device-compatibility",HardwareProfile.TEE)
        val client=IssuerHttpClient(cfg.url)
        val spki=KeyPairGenerator.getInstance("EC").apply{
            initialize(ECGenParameterSpec("secp256r1"))
        }.generateKeyPair().public.encoded
        val reply=CborCodec.decode(client.registrationChallenge(record(Cbor.Bstr(cfg.networkId),bytes(spki),Cbor.Text(cfg.pseudonym)))).dict()
        require(reply.values.keys==setOf(uint(0)))
        val challenge=reply[0].bytesValue().copy()
        require(challenge.size==32)
        val candidates=mutableListOf<Cbor>()
        for(profile in listOf(HardwareProfile.STRONGBOX,HardwareProfile.TEE)) {
            ensureActive()
            try {
                val proof=KeystoreManager.compatibilityEvidence(context,challenge,profile)
                candidates.add(record(bytes(proof.spki),Cbor.Arr(proof.chainDer.map{bytes(it)})))
            }catch(e:CancellationException){throw e}
            catch(e:Exception){ /* No usable proof for this profile; issuer decides based on submitted evidence. */ }
        }
        ensureActive()
        parseVerdict(client.deviceCompatibility(record(Cbor.Bstr(cfg.networkId),bytes(spki),bytes(challenge),Cbor.Arr(candidates))))
    }
    internal fun parseVerdict(raw:ByteArray):Boolean {
        val result=CborCodec.decode(raw).dict()
        require(result.values.keys==setOf(uint(0)))
        return when(result[0].uintValue()){0uL->false;1uL->true;else->error("Invalid compatibility verdict")}
    }
}
