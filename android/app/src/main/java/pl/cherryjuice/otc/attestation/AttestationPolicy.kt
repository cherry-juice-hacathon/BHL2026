package pl.cherryjuice.otc.attestation

import java.math.BigInteger
import java.security.cert.X509Certificate

enum class HardwareProfile(val securityLevel: Int) {
    TEE(1), STRONGBOX(2);

    companion object {
        /** Every candidate must independently pass the supplied security checks. */
        fun strongestPassing(test: (HardwareProfile) -> Unit): HardwareProfile? {
            for (profile in listOf(STRONGBOX, TEE)) {
                try {
                    test(profile)
                    return profile
                } catch (e: java.util.concurrent.CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // Ineligible hardware candidate; never fall back to software.
                }
            }
            return null
        }
    }
}
enum class ProofAge { NEW_KEY, HISTORICAL, READY_VALIDATED }

data class ModelProfile(val brand: String, val model: String, val profile: HardwareProfile)
data class ModelRule(val identity: ModelProfile, val newKeys: Boolean, val qualified: Boolean)

/**
 * Construct only from a locally authenticated issuer trust package plus local qualification rules.
 * Never populate roots, allowlist or revocations from the peer's proof.
 * Empty allowlists fail closed. Patch floors are local policy until defined in signed wire policy.
 */
class AttestationPolicy(
    roots: Set<X509Certificate>,
    rules: List<ModelRule>,
    revokedSerials: Set<BigInteger> = emptySet(),
    revokedModels: Set<ModelProfile> = emptySet(),
    val minOsPatch: Int,
    val minVendorPatch: Int = 0,
    val minBootPatch: Int = 0,
    val clockSkewMillis: Long = 0,
    val allowExperimental: Boolean = false,
    val maxCertificates: Int = 32
) {
    internal val roots = roots.toSet()
    private val models = rules.associateBy { it.identity }
    internal val revokedSerials = revokedSerials.toSet()
    private val revokedModels = revokedModels.toSet()

    init {
        require(this.roots.isNotEmpty())
        require(models.size == rules.size)
        require(minOsPatch > 0 && minVendorPatch >= 0 && minBootPatch >= 0)
        require(clockSkewMillis in 0..86_400_000L && maxCertificates in 1..32)
    }

    internal fun isExperimental(identity: ModelProfile): Boolean = models[identity]?.qualified != true

    fun permits(identity: ModelProfile, age: ProofAge): Boolean {
        val rule = models[identity] ?: return false
        return identity !in revokedModels && (rule.qualified || allowExperimental) &&
            (age == ProofAge.HISTORICAL || rule.newKeys)
    }
}

data class KeyAttestation(val spki: ByteArray, val chainDer: List<ByteArray>, val challenge: ByteArray)
data class VerifiedAttestation(val identity: ModelProfile, val osPatch: Int, val experimental: Boolean, val usageLimit: UsageLimitEvidence = UsageLimitEvidence.ATTESTED)
