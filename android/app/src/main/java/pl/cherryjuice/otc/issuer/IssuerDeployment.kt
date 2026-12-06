package pl.cherryjuice.otc.issuer

import pl.cherryjuice.otc.attestation.HardwareProfile
import pl.cherryjuice.otc.crypto.Ecdsa
import pl.cherryjuice.otc.protocol.Bytes
import java.util.Base64

/** Public deployment parameters provisioned independently of the HTTP API.
 * No server credentials or private keys belong in the APK.
 */
internal object IssuerDeployment {
    const val URL = "https://unplugpay.p4tkry.pl"
    const val NETWORK_HEX = "437802fbb7e71b563010b4c05110db9f8d373423c329b5d82611a58d32a8ce81"
    const val SPKI_BASE64 = "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAE/5fr0XWFgOuojkZLDrD7wCaBFKtTDOMDKxBkipma4l69+LtOYiOETwx/48wEEFy+Cz+QnZexL0ieGvd8r23C8w=="
    const val SPKI_SHA256 = "fa8d026b350f25f8397f24ab6cd7aa6e4ec98b41e5ce6069efc2c0b07f69cc6b"
    const val MIN_OS_PATCH = 202601

    fun matches(config: SetupConfig): Boolean {
        val pinned = setup(config.pseudonym, config.profile)
        return config.url.trimEnd('/') == pinned.url &&
            config.networkId == pinned.networkId && config.issuerSpki == pinned.issuerSpki
    }

    fun setup(pseudonym: String, profile: HardwareProfile): SetupConfig {
        val network = Bytes.of(NETWORK_HEX.chunked(2).map { it.toInt(16).toByte() }.toByteArray())
        val key = Base64.getDecoder().decode(SPKI_BASE64)
        val fingerprint = Ecdsa.sha256(key).joinToString("") { "%02x".format(it.toInt() and 255) }
        check(fingerprint == SPKI_SHA256) { "Invalid provisioned issuer key fingerprint" }
        Ecdsa.publicKey(key)
        // Retain the previous client's local policy for this deployment; signed server rules
        // and full attestation still govern eligibility. No model is locally qualified here.
        return SetupConfig(URL, network, Bytes.of(key), pseudonym.trim(), profile, MIN_OS_PATCH, true)
    }
}
