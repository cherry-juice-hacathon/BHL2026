package pl.cherryjuice.otc.proof

import pl.cherryjuice.otc.attestation.AttestationPolicy
import pl.cherryjuice.otc.protocol.*

internal operator fun Cbor.Dict.get(index: Int): Cbor = values.getValue(uint(index))
internal fun Cbor.dict() = this as Cbor.Dict
internal fun Cbor.bytesValue() = (this as Cbor.Bstr).value
internal fun Cbor.uintValue() = (this as Cbor.UInt).value
internal fun Cbor.array() = (this as Cbor.Arr).values
internal fun Cbor.textValue() = (this as Cbor.Text).value

/** The exact WalletCert signing domain is not specified in v0.2.
 * Supply an agreed local implementation, never one received from a peer.
 */
fun interface WalletCertificateMessage {
    fun encode(unsignedBody: Cbor.Dict): ByteArray
}

data class ProofPolicy(val hash: Bytes, val maxOutput: ULong, val maxInputs: Int,
                       val holdMax: ULong, val maxBundleBytes: Int, val maxNodes: Int,
                       val maxCertsPerProof: Int) {
    companion object {
        internal fun from(body: Cbor.Dict): ProofPolicy {
            fun limit(i: Int, max: Int): Int {
                val n=body[i].uintValue()
                require(n in 1uL..max.toULong()) { "Unsupported policy resource limit" }
                return n.toInt()
            }
            return ProofPolicy(ProtocolIds.policyHash(body),body[1].uintValue(),limit(2,1024),
                body[3].uintValue(),limit(4,16*1024*1024),limit(5,4096),limit(6,32))
        }
    }
}

/** Inputs from local authenticated trust storage, NOT from the peer's bundle. */
class ProofTrust(val networkId: Bytes, val issuerSpki: Bytes, val currentSignedPolicy: Cbor.Dict,
                 val attestationPolicy: AttestationPolicy, revokedWallets: Set<Bytes>,
                 quarantinedCoins: Set<Bytes>, val version: ULong) {
    val revokedWallets = revokedWallets.toSet()
    val quarantinedCoins = quarantinedCoins.toSet()
    init { require(networkId.size==32 && version>0uL) }
}

/** Independently derived session challenges and persisted local offer. The session layer
 * must authenticate both wallets and derive challenges from its negotiated context;
 * never fill these from the incoming proof. */
data class ExpectedPayment(val peerWalletId: Bytes, val receiverWalletId: Bytes,
                           val localOfferBody: Cbor.Dict, val originalSession: Cbor.Dict,
                           val receiverChallenge: Bytes, val changeChallenge: Bytes?)

enum class GraphMode { PREPARE, FINAL }
data class SignedSpend(val coinId: Bytes, val txId: Bytes, val body: Cbor.Dict, val witness: Bytes)
data class SpendConflict(val first: SignedSpend, val second: SignedSpend)

/** Contains only fully validated signed spends; callers persist conflicts independently. */
class GraphConflict(val conflicts: List<SpendConflict>) : IllegalArgumentException("Conflicting signed spends")

/** Internal constructor prevents creation of fake validated results outside module. */
class VerifiedGraph internal constructor(
    val txId: Bytes?, val payer: Bytes?, val receiver: Bytes?, val receiverCoin: Coin?,
    val policyHash: Bytes?, val mode: GraphMode?, val trustVersion: ULong,
    val coins: Map<Bytes,Coin>, val signedSpends: List<SignedSpend>,
    val inputIds: Set<Bytes>, val nodeCount: Int, val bundleBytes: Int,
    val experimental: Boolean
)

data class LocalAcceptanceState(val heldBalance: ULong, val otherReservations: ULong,
                                val creditedOrSpent: Set<Bytes>, val offerBoundTx: Bytes?,
                                val localKeyExists: Boolean, val verifiedSpends: Map<Bytes,SignedSpend>)

sealed interface AcceptanceResult {
    data object Allowed : AcceptanceResult
    data class Conflict(val evidence: List<SpendConflict>) : AcceptanceResult
    data class Rejected(val reason: String) : AcceptanceResult
}
