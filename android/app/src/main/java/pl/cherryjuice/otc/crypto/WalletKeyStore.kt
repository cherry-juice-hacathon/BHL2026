package pl.cherryjuice.otc.crypto

import android.app.KeyguardManager
import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.UUID

/** Wallet identity keys can be created before the first issuer trust package arrives. */
class WalletKeyStore(context:Context) {
    private val keyguard=requireNotNull(context.getSystemService(KeyguardManager::class.java))
    private fun store()=KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    fun generate():WalletKey {
        check(keyguard.isDeviceSecure) { "Secure screen lock required" }
        val alias="otc-wallet-"+UUID.randomUUID()
        val key=KeyPairGenerator.getInstance("EC","AndroidKeyStore").apply {
            initialize(KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_SIGN)
                .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                .setDigests(KeyProperties.DIGEST_SHA256).build())
        }.generateKeyPair()
        return WalletKey(alias,key.public.encoded)
    }
    fun publicKey(alias:String):ByteArray {
        require(alias.startsWith("otc-wallet-"))
        return requireNotNull(store().getCertificate(alias)) { "Missing wallet identity key" }.publicKey.encoded
    }
    fun sign(alias:String,message:ByteArray):ByteArray {
        require(alias.startsWith("otc-wallet-"))
        val key=store().getKey(alias,null) as PrivateKey
        return Ecdsa.normalize(Signature.getInstance("SHA256withECDSA").run {
            initSign(key);update(message);sign()
        })
    }
}
