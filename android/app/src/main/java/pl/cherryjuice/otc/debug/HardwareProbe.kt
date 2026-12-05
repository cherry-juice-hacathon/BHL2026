package pl.cherryjuice.otc.debug

import android.content.pm.PackageManager
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyInfo
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.SecureRandom
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors

class HardwareProbe(private val pm: PackageManager) {
    private fun store() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    fun capabilities(): String = buildString {
        appendLine("${Build.MANUFACTURER} ${Build.MODEL} / API ${Build.VERSION.SDK_INT}")
        appendLine("StrongBox: ${pm.hasSystemFeature(PackageManager.FEATURE_STRONGBOX_KEYSTORE)}")
        appendLine("Single-use feature: ${pm.hasSystemFeature(PackageManager.FEATURE_KEYSTORE_SINGLE_USE_KEY)}")
        appendLine("Limited-use feature: ${pm.hasSystemFeature(PackageManager.FEATURE_KEYSTORE_LIMITED_USE_KEY)}")
        appendLine("Local flags only; no attestation validation.")
    }

    fun run(race: Boolean, report: (String) -> Unit) {
        val alias = "otc-probe-" + UUID.randomUUID()
        val challenge = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val ks = store()
        try {
            val generator = KeyPairGenerator.getInstance("EC", "AndroidKeyStore")
            generator.initialize(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN)
                .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                .setDigests(KeyProperties.DIGEST_SHA256)
                .setIsStrongBoxBacked(true)
                .setMaxUsageCount(1)
                .setAttestationChallenge(challenge)
                .build())
            val pair = generator.generateKeyPair()
            val key = ks.getKey(alias, null) as java.security.PrivateKey
            val info = KeyFactory.getInstance("EC", "AndroidKeyStore").getKeySpec(key, KeyInfo::class.java)
            report("Security level: ${info.securityLevel}; StrongBox constant: ${KeyProperties.SECURITY_LEVEL_STRONGBOX}")
            check(info.securityLevel == KeyProperties.SECURITY_LEVEL_STRONGBOX) { "Not StrongBox" }
            report("Challenge: " + Base64.encodeToString(challenge, Base64.NO_WRAP))
            val chain = requireNotNull(ks.getCertificateChain(alias))
            report("Certificate chain: ${chain.size}; attestation OID present: " +
                ((chain.first() as java.security.cert.X509Certificate).getExtensionValue("1.3.6.1.4.1.11129.2.1.17") != null))
            chain.forEachIndexed { index, cert ->
                report("CERT[$index] DER: " + Base64.encodeToString(cert.encoded, Base64.NO_WRAP))
            }
            fun attempt(n: Int): Pair<Boolean, String> {
                val msg = "OTC/DEBUG/NOT-A-PAYMENT/$alias/$n".toByteArray(Charsets.UTF_8)
                return try {
                    val bytes = Signature.getInstance("SHA256withECDSA").run {
                        initSign(key); update(msg); sign()
                    }
                    val valid = Signature.getInstance("SHA256withECDSA").run {
                        initVerify(pair.public); update(msg); verify(bytes)
                    }
                    valid to "Attempt $n: signature produced; verifies=$valid"
                } catch (e: Exception) {
                    false to "Attempt $n: ${e.javaClass.simpleName}: ${e.message}"
                }
            }
            val results = if (!race) listOf(attempt(1), attempt(2)) else {
                val pool = Executors.newFixedThreadPool(2)
                val ready = CountDownLatch(2)
                val start = CountDownLatch(1)
                try {
                    val futures = (1..2).map { n -> pool.submit<Pair<Boolean, String>> {
                        ready.countDown(); start.await(); attempt(n)
                    } }
                    ready.await(); start.countDown()
                    futures.map { it.get() }
                } finally { pool.shutdownNow() }
            }
            results.forEach { report(it.second) }
            val count = results.count { it.first }
            report(when (count) {
                1 -> "OBSERVED: exactly one valid signature. Not proof of hardware enforcement."
                0 -> "INCONCLUSIVE: no valid signature."
                else -> "FAIL: two valid signatures!"
            })
        } finally {
            if (ks.containsAlias(alias)) ks.deleteEntry(alias)
        }
    }
}
