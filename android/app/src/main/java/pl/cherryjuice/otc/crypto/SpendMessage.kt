package pl.cherryjuice.otc.crypto

/**
 * Fixed CBOR message from §4.2, not a general CBOR codec.
 * Restricts coin signing to spend messages. Redeem/refresh are separate future operations.
 */
object SpendMessage {
    fun encode(txId: ByteArray, coinId: ByteArray): ByteArray {
        require(txId.size == 32 && coinId.size == 32)
        val domain = "OTC/SPEND/v1".toByteArray(Charsets.UTF_8)
        return byteArrayOf(0x83.toByte(), (0x60 + domain.size).toByte()) + domain +
            byteArrayOf(0x58, 0x20) + txId + byteArrayOf(0x58, 0x20) + coinId
    }
}
