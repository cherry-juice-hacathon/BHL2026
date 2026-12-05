package pl.cherryjuice.otc.crypto

import android.app.KeyguardManager
import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyInfo
import android.security.keystore.KeyProperties
import pl.cherryjuice.otc.attestation.*
import java.security.*
import java.security.spec.ECGenParameterSpec
import java.util.UUID

data class CoinKey(val alias: String, val proof: KeyAttestation, val attestation: VerifiedAttestation)
data class WalletKey(val alias: String, val spki: ByteArray)

/** No private key leaves AndroidKeyStore. A profile is selected explicitly; no silent fallback. */
class KeystoreManager(context: Context, private val verifier: AttestationVerifier) {
    private val keyguard = requireNotNull(context.getSystemService(KeyguardManager::class.java))
    private fun store() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    fun generateCoinKey(challenge: ByteArray, profile: HardwareProfile): CoinKey {
        require(challenge.size == 32)
        val nonce = challenge.copyOf()
        check(keyguard.isDeviceSecure) { "Secure screen lock required" }
        val alias = "otc-coin-" + UUID.randomUUID()
        val ks = store()
        try {
            val pair = KeyPairGenerator.getInstance("EC", "AndroidKeyStore").apply {
                initialize(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN)
                    .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                    .setDigests(KeyProperties.DIGEST_SHA256)
                    .setIsStrongBoxBacked(profile == HardwareProfile.STRONGBOX)
                    .setMaxUsageCount(1)
                    .setUserAuthenticationRequired(true)
                    .setUserAuthenticationParameters(0,
                        KeyProperties.AUTH_BIOMETRIC_STRONG or KeyProperties.AUTH_DEVICE_CREDENTIAL)
                    .setInvalidatedByBiometricEnrollment(false)
                    .setAttestationChallenge(nonce)
                    .setDevicePropertiesAttestationIncluded(true)
                    .build())
            }.generateKeyPair()
            val key = ks.getKey(alias, null) as PrivateKey
            val info = KeyFactory.getInstance("EC", "AndroidKeyStore").getKeySpec(key, KeyInfo::class.java)
            val expectedLevel = if (profile == HardwareProfile.STRONGBOX)
                KeyProperties.SECURITY_LEVEL_STRONGBOX else KeyProperties.SECURITY_LEVEL_TRUSTED_ENVIRONMENT
            check(info.securityLevel == expectedLevel && info.isUserAuthenticationRequired)
            val proof = KeyAttestation(pair.public.encoded,
                requireNotNull(ks.getCertificateChain(alias)).map { it.encoded }, nonce)
            val verified = verifier.verify(proof, nonce, ProofAge.NEW_KEY)
            check(verified.identity.profile == profile)
            return CoinKey(alias, proof, verified)
        } catch (e: Exception) {
            // Only delete a fresh key that was never published or used.
            try { ks.deleteEntry(alias) } catch (cleanup: Exception) { e.addSuppressed(cleanup) }
            throw e
        }
    }

    /** Persist the returned alias once at registration; do not generate on every launch. */
    fun generateWalletKey(): WalletKey {
        check(keyguard.isDeviceSecure)
        val alias = "otc-wallet-" + UUID.randomUUID()
        val pair = KeyPairGenerator.getInstance("EC", "AndroidKeyStore").apply {
            initialize(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN)
                .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                .setDigests(KeyProperties.DIGEST_SHA256).build())
        }.generateKeyPair()
        return WalletKey(alias, pair.public.encoded)
    }

    fun signWalletMessage(alias: String, canonicalMessage: ByteArray): ByteArray {
        require(alias.startsWith("otc-wallet-"))
        val key = store().getKey(alias, null) as PrivateKey
        return Ecdsa.normalize(Signature.getInstance("SHA256withECDSA").run {
            initSign(key)
            update(canonicalMessage)
            sign()
        })
    }

    internal fun beginCoinSignature(alias: String): Signature {
        require(alias.startsWith("otc-coin-"))
        val key = store().getKey(alias, null) as PrivateKey
        return Signature.getInstance("SHA256withECDSA").apply { initSign(key) }
    }
}
