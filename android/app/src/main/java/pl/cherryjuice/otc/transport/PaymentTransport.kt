package pl.cherryjuice.otc.transport

import kotlinx.coroutines.flow.Flow

interface PaymentTransport : AutoCloseable {
    suspend fun advertise(): TransportSession
    suspend fun discover(): TransportSession
}
interface TransportSession : AutoCloseable {
    val authToken: String
    val localEndpointId: String
    val peerEndpointId: String
    suspend fun accept(tokenConfirmed:Boolean)
    suspend fun send(bytes:ByteArray)
    fun incoming():Flow<ByteArray>
}
