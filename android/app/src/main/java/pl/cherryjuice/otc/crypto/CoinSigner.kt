package pl.cherryjuice.otc.crypto

import android.app.Activity
import android.hardware.biometrics.BiometricManager.Authenticators
import android.hardware.biometrics.BiometricPrompt
import android.os.CancellationSignal
import android.os.Looper
import android.security.keystore.KeyPermanentlyInvalidatedException
import java.util.concurrent.atomic.AtomicBoolean
import pl.cherryjuice.otc.protocol.Bytes
import pl.cherryjuice.otc.protocol.ProtocolIds

sealed interface CoinSignResult {
    data class Signed(val signature: ByteArray) : CoinSignResult
    data class Uncertain(val reason: String) : CoinSignResult
    data object Lost : CoinSignResult
}

/**
 * Call on UI thread AFTER durable immutable intent + SIGNING journal write.
 * All failed/cancelled operations are conservatively UNCERTAIN unless key invalidation is known.
 * Caller must never restore the input solely from this callback or retry a different message.
 */
class CoinSigner(private val keys: KeystoreManager) {
    fun signSpend(activity: Activity, alias: String, txId: ByteArray, coinId: ByteArray,
                  amountAndRecipient: String, callback: (CoinSignResult) -> Unit): CancellationSignal {
        return sign(activity,alias,SpendMessage.encode(txId,coinId),amountAndRecipient,callback)
    }
    fun signRedeem(activity:Activity,alias:String,requestId:Bytes,coinId:Bytes,label:String,
                   callback:(CoinSignResult)->Unit):CancellationSignal=
        sign(activity,alias,ProtocolIds.redeemMessage(requestId,coinId),label,callback)
    fun signRefresh(activity:Activity,alias:String,requestId:Bytes,coinId:Bytes,label:String,
                    callback:(CoinSignResult)->Unit):CancellationSignal=
        sign(activity,alias,ProtocolIds.refreshMessage(requestId,coinId),label,callback)

    private fun sign(activity:Activity,alias:String,message:ByteArray,amountAndRecipient:String,
                     callback:(CoinSignResult)->Unit):CancellationSignal {
        require(Looper.myLooper() == Looper.getMainLooper())
        require(amountAndRecipient.isNotBlank())
        val cancellation = CancellationSignal()
        val completed = AtomicBoolean(false)
        fun finish(result: CoinSignResult) {
            if (completed.compareAndSet(false, true)) callback(result)
        }
        try {
            val signature = keys.beginCoinSignature(alias)
            val prompt = BiometricPrompt.Builder(activity)
                .setTitle("Potwierdź wydanie monety")
                .setSubtitle(amountAndRecipient)
                .setAllowedAuthenticators(Authenticators.BIOMETRIC_STRONG or Authenticators.DEVICE_CREDENTIAL)
                .build()
            prompt.authenticate(BiometricPrompt.CryptoObject(signature), cancellation,
                activity.mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                        if (completed.get()) return
                        val outcome = try {
                            val authorized = requireNotNull(result.cryptoObject?.signature)
                            check(authorized === signature)
                            authorized.update(message)
                            CoinSignResult.Signed(Ecdsa.normalize(authorized.sign()))
                        } catch (_: KeyPermanentlyInvalidatedException) {
                            CoinSignResult.Lost
                        } catch (e: Exception) {
                            CoinSignResult.Uncertain(e.javaClass.simpleName)
                        }
                        finish(outcome)
                    }
                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                        finish(CoinSignResult.Uncertain("Authentication error: " + errorCode))
                    }
                })
        } catch (_: KeyPermanentlyInvalidatedException) {
            finish(CoinSignResult.Lost)
        } catch (e: Exception) {
            finish(CoinSignResult.Uncertain(e.javaClass.simpleName))
        }
        return cancellation
    }
}
