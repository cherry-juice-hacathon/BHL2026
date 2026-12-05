package pl.cherryjuice.otc.crypto

import pl.cherryjuice.otc.protocol.Bytes
import pl.cherryjuice.otc.protocol.ProtocolIds

/** Shared canonical encoding; coin signing remains restricted to spend messages. */
object SpendMessage {
    fun encode(txId: ByteArray, coinId: ByteArray): ByteArray =
        ProtocolIds.spendMessage(Bytes.of(txId),Bytes.of(coinId))
}
