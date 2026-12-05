package pl.cherryjuice.otc.wallet

import pl.cherryjuice.otc.protocol.*

enum class CoinState {
    AVAILABLE, PREPARED, SIGNING, SIGNATURE_SAVED, SIGNED_PENDING, DELIVERED, SETTLED, SPENT_KNOWN, UNCERTAIN, LOST, QUARANTINED
}

data class LocalCoin(val coin: Coin, val alias: String, val state: CoinState, val proofBytes: Int)
data class CoinSelection(val inputs: List<LocalCoin>, val total: ULong, val change: ULong)
data class SigningTicket(val txId: Bytes, val coinId: Bytes, val alias: String)
data class PendingDelivery(val txId: Bytes, val transaction: Bytes, val ancestorBundle: Bytes,
                           val readyReceipt: Bytes, val originalSessionId: Bytes, val peer: Bytes)
data class AcceptedPayment(val txId: Bytes, val coinId: Bytes, val originalSessionId: Bytes, val peer: Bytes)

sealed interface ReceiveResult {
    data class Accepted(val record: AcceptedPayment, val replay: Boolean) : ReceiveResult
    data class Rejected(val reason: String) : ReceiveResult
    data class Conflict(val count: Int) : ReceiveResult
}

/** Deterministic greedy selection; not an optimal coin-change solver. */
object CoinSelector {
    fun select(coins: List<LocalCoin>, amount: ULong, maxInputs: Int): CoinSelection? {
        require(amount > 0uL && maxInputs in 1..1024)
        val eligible=coins.filter { it.state==CoinState.AVAILABLE }
        require(eligible.map { it.coin.coinId }.distinct().size==eligible.size)
        val single=eligible.filter { it.coin.output.amount>=amount }
            .minWithOrNull(compareBy<LocalCoin> { it.coin.output.amount }.thenBy { it.coin.coinId })
        val selected=if(single!=null) listOf(single) else {
            val result=mutableListOf<LocalCoin>()
            var total=0uL
            for(c in eligible.sortedWith(compareByDescending<LocalCoin> { it.coin.output.amount }.thenBy { it.coin.coinId }).take(maxInputs)) {
                if(c.coin.output.amount>ULong.MAX_VALUE-total) return null
                total+=c.coin.output.amount
                result.add(c)
                if(total>=amount) break
            }
            if(total<amount) return null
            result
        }
        val total=ProtocolSchema.checkedSum(selected.map { it.coin.output.amount })
        return CoinSelection(selected.sortedBy { it.coin.coinId },total,total-amount)
    }
}

/** Only unsigned inputs of an existing intent are listed. */
data class SigningPlan(val txId:Bytes,val amount:ULong,val peerName:String,val remaining:List<Bytes>)
