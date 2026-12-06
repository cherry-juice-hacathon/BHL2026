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

internal enum class AttestationPolicyReason(val description:String) {
    MODEL_NOT_LISTED("Kombinacja modelu, profilu i rodzaju 405 nie znajduje się na liście dopuszczonych urządzeń emitenta."),
    MODEL_REVOKED("Wariant urządzenia został odwołany przez emitenta."),
    MODEL_NOT_QUALIFIED("Wariant urządzenia nie ma wymaganej kwalifikacji emitenta."),
    NEW_KEYS_DISABLED("Emitent nie zezwala na tworzenie nowych kluczy dla tego modelu i profilu.")
}
internal class AttestationPolicyException(val reason:AttestationPolicyReason) : IllegalArgumentException(reason.name)

data class ModelProfile(val brand: String, val model: String, val profile: HardwareProfile)
data class ModelRule(val identity: ModelProfile, val newKeys: Boolean, val qualified: Boolean, val usage: UsageLimitEvidence? = null, val locallyQualified: Boolean = qualified)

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
    val maxCertificates: Int = 32,
    revokedVariants: Set<Pair<ModelProfile,UsageLimitEvidence>> = emptySet()
) {
    internal val roots = roots.toSet()
    private val models = rules.associateBy { it.identity to it.usage }
    private val revokedVariants = revokedVariants.toSet()
    internal val revokedSerials = revokedSerials.toSet()
    private val revokedModels = revokedModels.toSet()

    init {
        require(this.roots.isNotEmpty())
        require(models.size == rules.size)
        require(rules.all { it.usage==null || it.usage.accepted })
        require(rules.groupBy { it.identity }.values.none { group -> group.size>1 && group.any { it.usage==null } })
        require(minOsPatch > 0 && minVendorPatch >= 0 && minBootPatch >= 0)
        require(clockSkewMillis in 0..86_400_000L && maxCertificates in 1..32)
    }

    private fun rule(identity:ModelProfile,usage:UsageLimitEvidence?)=models[identity to usage] ?: models[identity to null]
    internal fun isExperimental(identity: ModelProfile,usage:UsageLimitEvidence?=null): Boolean = rule(identity,usage)?.locallyQualified != true

    internal fun rejectionReason(identity:ModelProfile, age:ProofAge, usage:UsageLimitEvidence?=null):AttestationPolicyReason? {
        if(identity in revokedModels || (usage!=null && (identity to usage) in revokedVariants))return AttestationPolicyReason.MODEL_REVOKED
        val rule=rule(identity,usage) ?: return AttestationPolicyReason.MODEL_NOT_LISTED
        if(!rule.qualified && !allowExperimental)return AttestationPolicyReason.MODEL_NOT_QUALIFIED
        if(age!=ProofAge.HISTORICAL && !rule.newKeys)return AttestationPolicyReason.NEW_KEYS_DISABLED
        return null
    }
    fun permits(identity: ModelProfile, age: ProofAge, usage:UsageLimitEvidence?=null): Boolean = rejectionReason(identity,age,usage)==null
}

data class KeyAttestation(val spki: ByteArray, val chainDer: List<ByteArray>, val challenge: ByteArray)
data class VerifiedAttestation(val identity: ModelProfile, val osPatch: Int, val experimental: Boolean, val usageLimit: UsageLimitEvidence = UsageLimitEvidence.ATTESTED)
