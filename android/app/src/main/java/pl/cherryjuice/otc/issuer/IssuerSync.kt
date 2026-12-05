package pl.cherryjuice.otc.issuer

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.currentCoroutineContext
import pl.cherryjuice.otc.protocol.*
import pl.cherryjuice.otc.wallet.WalletRuntime

/** Foreground-triggered synchronization, serialized with other wallet actions by WalletActivity.
 * Only signed, monotonic trust and signed settlement results can modify wallet state.
 */
internal class IssuerSync(context: Context, private val runtime: WalletRuntime, private val client: IssuerHttpClient) {
    private val settlement = SettlementClient(context, runtime, client)

    suspend fun run(): Boolean = withContext(Dispatchers.IO) {
        val raw = client.trust(record())
        val encoded = unwrapTrust(raw)
        runtime.trust.accept(encoded)
        currentCoroutineContext().ensureActive()
        val pending = settlement.hasPendingReport() ||
            runtime.wallet.settlementProofs().isNotEmpty() ||
            runtime.wallet.onlineIntents().any { it.state == "SIGNED_PENDING" }
        if (pending) settlement.upload()
        pending
    }

    companion object {
        // NestJS issuer returns a canonical CBOR byte string containing the signed TrustPackage.
        internal fun unwrapTrust(response: ByteArray): ByteArray =
            (CborCodec.decode(response, CborLimits(maxBytes = 1024 * 1024)) as Cbor.Bstr).value.copy()
    }
}
