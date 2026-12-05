package pl.cherryjuice.otc.ui

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyInfo
import android.security.keystore.KeyProperties
import org.bouncycastle.asn1.*
import pl.cherryjuice.otc.attestation.AttestationVerifier
import pl.cherryjuice.otc.attestation.HardwareProfile
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import java.util.UUID

/** Feature flags are diagnostic only. Local evidence is not issuer qualification. */
internal data class ActivationPreflight(
    val online: Boolean,
    val secureLock: Boolean,
    val singleUse: Boolean,
    val limitedUse: Boolean,
    val strongBox: Boolean
) {
    val hasUsageHint: Boolean get() = singleUse || limitedUse

    fun failure(profile: HardwareProfile): String? = when {
        !online -> "Połącz się z Internetem"
        !secureLock -> "Ustaw bezpieczną blokadę ekranu"
        profile == HardwareProfile.STRONGBOX && !strongBox -> "StrongBox niedostępny"
        else -> null
    }

    /** Disposable key, exact payment-key parameters, no signature and no software fallback.
     * Local check only; actual coin generation still validates issuer-pinned roots and policy.
     */
    fun probe(profile: HardwareProfile) {
        failure(profile)?.let { throw IllegalArgumentException(it) }
        val alias = "otc-preflight-" + UUID.randomUUID()
        val challenge = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        try {
            val pair = KeyPairGenerator.getInstance("EC", "AndroidKeyStore").apply {
                initialize(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN)
                    .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                    .setDigests(KeyProperties.DIGEST_SHA256)
                    .setIsStrongBoxBacked(profile == HardwareProfile.STRONGBOX)
                    .setMaxUsageCount(1)
                    .setUserAuthenticationRequired(true)
                    .setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG or KeyProperties.AUTH_DEVICE_CREDENTIAL)
                    .setInvalidatedByBiometricEnrollment(false)
                    .setAttestationChallenge(challenge)
                    .setDevicePropertiesAttestationIncluded(true)
                    .build())
            }.generateKeyPair()
            val key = store.getKey(alias, null) as PrivateKey
            val info = KeyFactory.getInstance("EC", "AndroidKeyStore").getKeySpec(key, KeyInfo::class.java)
            check(info.securityLevel == profile.securityLevel && info.isUserAuthenticationRequired) {
                "Klucz nie ma wymaganego poziomu sprzętowego lub autoryzacji"
            }
            val chain = requireNotNull(store.getCertificateChain(alias)) { "Brak łańcucha atestacji" }
                .map { it as X509Certificate }
            check(chain.size >= 2 && chain.first().publicKey.encoded.contentEquals(pair.public.encoded)) {
                "Niepoprawny łańcuch atestacji"
            }
            chain.zipWithNext().forEach { (child, parent) -> child.verify(parent.publicKey) }
            val leaf = chain.first()
            val ext = requireNotNull(leaf.getExtensionValue(AttestationVerifier.OID)) { "Brak rozszerzenia atestacji" }
            val desc = ASN1Sequence.getInstance(ASN1OctetString.getInstance(ASN1Primitive.fromByteArray(ext)).octets)
            check(desc.size() == 8 &&
                ASN1Enumerated.getInstance(desc.getObjectAt(1)).intValueExact() == profile.securityLevel &&
                ASN1Enumerated.getInstance(desc.getObjectAt(3)).intValueExact() == profile.securityLevel &&
                ASN1OctetString.getInstance(desc.getObjectAt(4)).octets.contentEquals(challenge)) {
                "Atestacja nie odpowiada wybranemu profilowi lub wyzwaniu"
            }
            fun usageTags(index: Int): List<ASN1TaggedObject> {
                val list = ASN1Sequence.getInstance(desc.getObjectAt(index))
                return (0 until list.size()).map { ASN1TaggedObject.getInstance(list.getObjectAt(it)) }
                    .filter { it.tagNo == 405 }
            }
            val hw = usageTags(7)
            check(usageTags(6).isEmpty() && hw.size == 1 && hw.single().isExplicit &&
                hw.single().tagClass == BERTags.CONTEXT_SPECIFIC &&
                ASN1Integer.getInstance(hw.single().explicitBaseObject).intValueExact() == 1) {
                "Brak sprzętowego usageCountLimit=1 w atestacji"
            }
        } finally {
            if (store.containsAlias(alias)) store.deleteEntry(alias)
        }
    }
}
