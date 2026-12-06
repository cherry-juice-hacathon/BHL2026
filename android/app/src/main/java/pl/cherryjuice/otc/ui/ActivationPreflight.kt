package pl.cherryjuice.otc.ui

import android.app.Activity
import android.hardware.biometrics.BiometricManager.Authenticators
import android.hardware.biometrics.BiometricPrompt
import android.os.CancellationSignal
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyInfo
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import kotlinx.coroutines.*
import org.bouncycastle.asn1.*
import pl.cherryjuice.otc.attestation.*
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.*
import java.security.spec.ECGenParameterSpec
import java.util.UUID
import java.util.concurrent.CancellationException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal data class LocalCompatibility(val profile: HardwareProfile, val limit: UsageLimitEvidence)
internal class ProbeInterrupted : CancellationException("Test zabezpieczeń przerwany")

/** Local compatibility, never a substitute for issuer-pinned attestation or rollback tests. */
internal class ActivationPreflight(private val secureLock: Boolean) {
    suspend fun selectStrongest(test: suspend (HardwareProfile) -> UsageLimitEvidence): LocalCompatibility? {
        if (!secureLock) return null
        var fallback: LocalCompatibility? = null
        for (profile in listOf(HardwareProfile.STRONGBOX, HardwareProfile.TEE)) {
            currentCoroutineContext().ensureActive()
            try {
                val limit = test(profile)
                if (limit == UsageLimitEvidence.ATTESTED) return LocalCompatibility(profile, limit)
                if (limit == UsageLimitEvidence.SOFTWARE_ENFORCED && fallback == null) fallback = LocalCompatibility(profile, limit)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Both profiles must independently pass the local test. Only a hardware-backed key with an attested limit is eligible.
            }
        }
        return fallback
    }

    private fun store() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    /** Test the real payment-key configuration, with an authenticated signature on a
     * disposable, non-payment message. A second attempt must demonstrably exhaust the key.
     * A cancelled prompt or unrelated provider error is NOT evidence of exhaustion.
     */
    suspend fun probe(activity: Activity, profile: HardwareProfile): UsageLimitEvidence {
        check(secureLock) { "Ustaw bezpieczną blokadę ekranu" }
        val alias = "otc-preflight-" + UUID.randomUUID()
        val challenge = ByteArray(32).also { SecureRandom().nextBytes(it) }
        try {
            val (key, publicKey, evidence) = withContext(Dispatchers.IO) {
                val ks = store()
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
                val privateKey = ks.getKey(alias, null) as PrivateKey
                val info = KeyFactory.getInstance("EC", "AndroidKeyStore").getKeySpec(privateKey, KeyInfo::class.java)
                check(info.securityLevel == profile.securityLevel && info.isUserAuthenticationRequired)
                val chain = requireNotNull(ks.getCertificateChain(alias)).map { it as X509Certificate }
                check(chain.size in 2..32 && chain.distinct().size == chain.size)
                val leaf = chain.asReversed().firstOrNull { it.getExtensionValue(AttestationVerifier.OID) != null }
                    ?: error("Brak atestacji")
                check(leaf == chain.first() && leaf.basicConstraints < 0 &&
                    leaf.publicKey.encoded.contentEquals(pair.public.encoded))
                chain.zipWithNext().forEach { (child, parent) ->
                    check(child.issuerX500Principal == parent.subjectX500Principal)
                    child.verify(parent.publicKey)
                }
                // Validate path structure with the presented root only for local preflight.
                // This does NOT establish trust in that root. Registration uses issuer pins.
                val root = chain.last()
                check(root.basicConstraints >= 0)
                val factory = CertificateFactory.getInstance("X.509")
                val params = PKIXParameters(setOf(TrustAnchor(root, null))).apply { isRevocationEnabled = false }
                CertPathValidator.getInstance("PKIX").validate(factory.generateCertPath(chain.dropLast(1)), params)
                val ext = requireNotNull(leaf.getExtensionValue(AttestationVerifier.OID))
                val desc = ASN1Sequence.getInstance(ASN1OctetString.getInstance(ASN1Primitive.fromByteArray(ext)).octets)
                check(desc.size() == 8 &&
                    ASN1Enumerated.getInstance(desc.getObjectAt(1)).intValueExact() == profile.securityLevel &&
                    ASN1Enumerated.getInstance(desc.getObjectAt(3)).intValueExact() == profile.securityLevel &&
                    ASN1OctetString.getInstance(desc.getObjectAt(4)).octets.contentEquals(challenge))
                val hardware = ASN1Sequence.getInstance(desc.getObjectAt(7))
                val bootTags = (0 until hardware.size()).map { ASN1TaggedObject.getInstance(hardware.getObjectAt(it)) }
                    .filter { it.tagNo == 704 }
                val bootTag = bootTags.single()
                check(bootTag.tagClass == BERTags.CONTEXT_SPECIFIC && bootTag.isExplicit)
                val boot = ASN1Sequence.getInstance(bootTag.explicitBaseObject)
                check(boot.size() in 3..4 && ASN1Boolean.getInstance(boot.getObjectAt(1)).isTrue &&
                    ASN1Enumerated.getInstance(boot.getObjectAt(2)).intValueExact() == 0) { "Verified boot required" }
                val limit = UsageLimitParser.classify(desc.getObjectAt(6), desc.getObjectAt(7))
                check(limit.accepted) { "Nieprawidłowy limit użycia" }
                Triple(privateKey, pair.public, limit)
            }
            val first = "OTC/PREFLIGHT/NOT-A-PAYMENT/1/".toByteArray() + challenge
            val second = "OTC/PREFLIGHT/NOT-A-PAYMENT/2/".toByteArray() + challenge
            val signed = authenticatedSign(activity, key, first)
            check(withContext(Dispatchers.IO) {
                Signature.getInstance("SHA256withECDSA").run { initVerify(publicKey); update(first); verify(signed) }
            }) { "Niepoprawny pierwszy podpis testowy" }
            try {
                authenticatedSign(activity, key, second)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val exhausted = withContext(Dispatchers.IO) {
                    generateSequence<Throwable>(e) { it.cause }.take(12).any { it is KeyPermanentlyInvalidatedException } ||
                        !store().containsAlias(alias)
                }
                check(exhausted) { "Nie można potwierdzić wyczerpania klucza" }
                return evidence
            }
            error("Klucz testowy pozwolił na drugi podpis")
        } finally {
            withContext(NonCancellable + Dispatchers.IO) {
                val ks = store()
                if (ks.containsAlias(alias)) ks.deleteEntry(alias)
            }
        }
    }

    private suspend fun authenticatedSign(activity: Activity, key: PrivateKey, message: ByteArray): ByteArray =
        withContext(Dispatchers.Main.immediate) {
            val signature = Signature.getInstance("SHA256withECDSA").apply { initSign(key) }
            suspendCancellableCoroutine { continuation ->
                val signal = CancellationSignal()
                val prompt = BiometricPrompt.Builder(activity)
                    .setTitle("Sprawdź zabezpieczenia telefonu")
                    .setSubtitle("Test klucza jednorazowego — bez płatności")
                    .setAllowedAuthenticators(Authenticators.BIOMETRIC_STRONG or Authenticators.DEVICE_CREDENTIAL)
                    .build()
                continuation.invokeOnCancellation { signal.cancel() }
                prompt.authenticate(BiometricPrompt.CryptoObject(signature), signal, activity.mainExecutor,
                    object : BiometricPrompt.AuthenticationCallback() {
                        override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                            if (!continuation.isActive) return
                            try {
                                val authorized = requireNotNull(result.cryptoObject?.signature)
                                check(authorized === signature)
                                authorized.update(message)
                                continuation.resume(authorized.sign())
                            } catch (e: Exception) {
                                continuation.resumeWithException(e)
                            }
                        }
                        override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                            if (continuation.isActive) continuation.resumeWithException(ProbeInterrupted())
                        }
                    })
            }
        }
}
