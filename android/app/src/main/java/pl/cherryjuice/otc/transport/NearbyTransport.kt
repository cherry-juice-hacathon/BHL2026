package pl.cherryjuice.otc.transport

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import com.google.android.gms.nearby.Nearby
import com.google.android.gms.nearby.connection.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import java.io.ByteArrayInputStream
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/**
 * One foreground, point-to-point connection per instance. App-defined ephemeral endpoint
 * identifiers are exchanged as Nearby endpoint names (the API does not expose a local ID).
 * These are bound into SESSION_AUTH, never treated as identity credentials.
 * Only call from the payment screen and close on stop. No service/background discovery.
 */
class NearbyTransport(context:Context, private val maxBytes:Int=1024*1024):PaymentTransport {
    companion object {
        const val SERVICE="pl.cherryjuice.otc.transport.v1"
        const val CONTROL_BYTES=16*1024
        fun permissions():Array<String> = arrayOf(Manifest.permission.BLUETOOTH_SCAN,
            Manifest.permission.BLUETOOTH_ADVERTISE,Manifest.permission.BLUETOOTH_CONNECT,
            if(Build.VERSION.SDK_INT>=33) Manifest.permission.NEARBY_WIFI_DEVICES else Manifest.permission.ACCESS_FINE_LOCATION)
    }
    private val app=context.applicationContext
    private val client=Nearby.getConnectionsClient(app)
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.IO)
    private val started=AtomicBoolean(false)
    private val closed=AtomicBoolean(false)
    private val offered=CompletableDeferred<Session>()
    private val logicalId=UUID.randomUUID().toString()
    private var endpoint:String?=null
    private var session:Session?=null

    init { require(maxBytes in CONTROL_BYTES..1024*1024) }
    private fun fail(e:Throwable) {
        offered.completeExceptionally(e)
        session?.failed(e)
        close()
    }
    private val lifecycle=object:ConnectionLifecycleCallback() {
        override fun onConnectionInitiated(id:String,info:ConnectionInfo) {
            if(closed.get() || (endpoint!=null && endpoint!=id) || session!=null) {
                client.rejectConnection(id); return
            }
            try {
                val peer=info.endpointName
                require(UUID.fromString(peer).toString()==peer && peer!=logicalId)
                val token=info.authenticationDigits
                require(token.isNotBlank())
                endpoint=id
                client.stopAdvertising();client.stopDiscovery()
                val s=Session(id,token,peer)
                session=s
                offered.complete(s)
            } catch(e:Exception) { client.rejectConnection(id); fail(e) }
        }
        override fun onConnectionResult(id:String,resolution:ConnectionResolution) {
            val s=session ?: return
            if(id!=endpoint) return
            if(resolution.status.isSuccess && s.confirmed.get()) s.connected.complete(Unit)
            else fail(IllegalStateException("Connection rejected"))
        }
        override fun onDisconnected(id:String) {
            if(id==endpoint) fail(IllegalStateException("Nearby disconnected"))
        }
    }
    private val discovery=object:EndpointDiscoveryCallback() {
        override fun onEndpointFound(id:String,info:DiscoveredEndpointInfo) {
            if(closed.get() || endpoint!=null || info.serviceId!=SERVICE) return
            // MVP: first discovered endpoint; explicit matching token still required.
            endpoint=id
            client.stopDiscovery()
            client.requestConnection(logicalId,id,lifecycle).addOnFailureListener { fail(it) }
        }
        override fun onEndpointLost(id:String) {}
    }
    private suspend fun start(receiver:Boolean):TransportSession=withTimeout(60_000) {
        require(!closed.get() && started.compareAndSet(false,true))
        try {
            require(permissions().all { app.checkSelfPermission(it)==PackageManager.PERMISSION_GRANTED }) { "Nearby permissions missing" }
            val task=if(receiver) client.startAdvertising(logicalId,SERVICE,lifecycle,
                AdvertisingOptions.Builder().setStrategy(Strategy.P2P_POINT_TO_POINT).build())
            else client.startDiscovery(SERVICE,discovery,
                DiscoveryOptions.Builder().setStrategy(Strategy.P2P_POINT_TO_POINT).build())
            task.addOnFailureListener { fail(it) }
            offered.await()
        } catch(e:Exception) { close();throw e }
    }
    override suspend fun advertise()=start(true)
    override suspend fun discover()=start(false)

    private inner class Session(private val id:String,override val authToken:String,
                                override val peerEndpointId:String):TransportSession {
        override val localEndpointId=logicalId
        val confirmed=AtomicBoolean(false)
        val connected=CompletableDeferred<Unit>()
        private val inbox=Channel<ByteArray>(4)
        private val reading=AtomicBoolean(false)
        private val sending=AtomicBoolean(false)
        private val outgoing=java.util.concurrent.ConcurrentHashMap<Long,CompletableDeferred<Unit>>()
        private val callback=object:PayloadCallback() {
            override fun onPayloadReceived(endpointId:String,payload:Payload) {
                if(endpointId!=id || !connected.isCompleted || closed.get()) {
                    client.cancelPayload(payload.id);fail(IllegalStateException("Unexpected payload"));return
                }
                when(payload.type) {
                    Payload.Type.BYTES -> {
                        val bytes=payload.asBytes()
                        if(bytes==null || bytes.isEmpty() || bytes.size>CONTROL_BYTES ||
                            !inbox.trySend(bytes.copyOf()).isSuccess) fail(IllegalStateException("Invalid control payload"))
                    }
                    Payload.Type.STREAM -> {
                        if(!reading.compareAndSet(false,true)) { client.cancelPayload(payload.id);fail(IllegalStateException("Concurrent stream"));return }
                        scope.launch {
                            try {
                                val stream=requireNotNull(payload.asStream()).asInputStream()
                                val bytes=stream.use { it.readBounded(maxBytes) }
                                require(bytes.isNotEmpty())
                                check(inbox.trySend(bytes).isSuccess)
                            } catch(e:Exception) { client.cancelPayload(payload.id);fail(e) }
                            finally { reading.set(false) }
                        }
                    }
                    else -> { client.cancelPayload(payload.id);fail(IllegalStateException("File payload forbidden")) }
                }
            }
            override fun onPayloadTransferUpdate(endpointId:String,update:PayloadTransferUpdate) {
                if(endpointId!=id) return
                val result=outgoing[update.payloadId]
                when(update.status) {
                    PayloadTransferUpdate.Status.SUCCESS -> result?.complete(Unit)
                    PayloadTransferUpdate.Status.FAILURE,PayloadTransferUpdate.Status.CANCELED ->
                        fail(IllegalStateException("Payload failed"))
                }
            }
        }
        override suspend fun accept(tokenConfirmed:Boolean) {
            if(!tokenConfirmed) { client.rejectConnection(id);close();error("Token rejected") }
            require(confirmed.compareAndSet(false,true))
            try {
                client.acceptConnection(id,callback).addOnFailureListener { fail(it) }
                withTimeout(60_000) { connected.await() }
            } catch(e:Exception) { close();throw e }
        }
        override suspend fun send(bytes:ByteArray) {
            require(!closed.get() && bytes.size in 1..maxBytes && sending.compareAndSet(false,true))
            try {
                connected.await()
                val data=bytes.copyOf()
                val payload=if(data.size<=CONTROL_BYTES) Payload.fromBytes(data)
                    else Payload.fromStream(ByteArrayInputStream(data))
                val done=CompletableDeferred<Unit>()
                outgoing[payload.id]=done
                try {
                    client.sendPayload(id,payload).addOnFailureListener { done.completeExceptionally(it) }
                    withTimeout(60_000) { done.await() }
                } finally { outgoing.remove(payload.id) }
            } catch(e:Exception) { close();throw e }
            finally { sending.set(false) }
        }
        override fun incoming():Flow<ByteArray> = inbox.receiveAsFlow()
        fun failed(e:Throwable) {
            connected.completeExceptionally(e);inbox.close(e)
            outgoing.values.forEach { it.completeExceptionally(e) }
        }
        override fun close()=this@NearbyTransport.close()
    }
    override fun close() {
        if(!closed.compareAndSet(false,true)) return
        val e=IllegalStateException("Transport closed")
        offered.completeExceptionally(e);session?.failed(e)
        client.stopAdvertising();client.stopDiscovery();client.stopAllEndpoints()
        scope.cancel()
    }
}
