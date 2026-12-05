package pl.cherryjuice.otc.wallet

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import pl.cherryjuice.otc.crypto.Ecdsa
import pl.cherryjuice.otc.attestation.*
import pl.cherryjuice.otc.issuer.WalletCertificates
import pl.cherryjuice.otc.proof.*
import pl.cherryjuice.otc.protocol.*
import pl.cherryjuice.otc.protocol.ProtocolSchema.Type
import java.security.KeyStore

/**
 * Local storage for one wallet/network. Calls are blocking: run off the UI thread.
 * currentTrust must return the latest authenticated LOCAL snapshot, never peer data.
 * All future trust writes must share the same DB transaction/serialization boundary.
 * Only one repository instance per wallet is supported; recover once before starting signers.
 */
class WalletRepository internal constructor(
    private val db: WalletDatabase, private val networkId: Bytes, private val walletId: Bytes,
    private val verifier: ProofVerifier, private val currentTrust: ()->ProofTrust,
    private val localSpki: (String)->Bytes?
): AutoCloseable {
    constructor(context:Context,networkId:Bytes,walletId:Bytes,verifier:ProofVerifier,
                currentTrust:()->ProofTrust):this(
        WalletDatabase(context,"otc-"+networkId.hex()+"-"+walletId.hex()+".db"),
        networkId,walletId,verifier,currentTrust,{ alias ->
            val ks=KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            if(!ks.containsAlias(alias)) null else ks.getCertificate(alias)?.publicKey?.encoded?.let(Bytes::of)
        })

    init { require(networkId.size==32 && walletId.size==32) }
    private fun trust():ProofTrust=currentTrust().also { require(it.networkId==networkId) }
    private fun policy(t:ProofTrust):ProofPolicy {
        val p=ProofPolicy.from(t.currentSignedPolicy[0].dict())
        require(Ecdsa.verify(t.issuerSpki.copy(),ProtocolIds.policyMessage(p.hash),t.currentSignedPolicy[1].bytesValue().copy()))
        require(p.maxBundleBytes<=STORAGE_MAX_BYTES) { "Policy exceeds local storage ceiling" }
        return p
    }
    private fun keyMatches(alias:String,spki:Bytes):Boolean =
        alias.startsWith("otc-coin-") && localSpki(alias)==spki
    private fun requireLocalKey(alias:String,spki:Bytes) { require(keyMatches(alias,spki)) { "Missing or wrong local key" } }
    private fun coins(d:SQLiteDatabase):List<LocalCoin> {
        val result=mutableListOf<LocalCoin>()
        d.rows("SELECT origin,output_index,output,alias,state,length(proof) FROM coins") { c ->
            val coin=Coin(c.getString(0).idBytes(),c.getString(1).toULong(),Output.fromCbor(decode(c.getBlob(2))))
            result.add(LocalCoin(coin,c.getString(3),CoinState.valueOf(c.getString(4)),c.getInt(5)))
        }
        return result
    }
    private fun quarantined(d:SQLiteDatabase,id:Bytes,t:ProofTrust):Boolean {
        if(id in t.quarantinedCoins) return true
        var blocked=false
        d.rows("SELECT ancestor FROM dependencies WHERE coin_id=?",id.hex()) { c ->
            if(c.getString(0).idBytes() in t.quarantinedCoins) blocked=true
        }
        return blocked || d.one("SELECT 1 FROM quarantine q JOIN dependencies a ON q.coin_id=a.ancestor WHERE a.coin_id=? LIMIT 1",id.hex()) { true }==true
    }
    private fun available(d:SQLiteDatabase,t:ProofTrust)=coins(d).filter {
        it.state==CoinState.AVAILABLE && walletId !in t.revokedWallets &&
            keyMatches(it.alias,it.coin.output.ownerSpki) && !quarantined(d,it.coin.coinId,t) &&
            d.one("SELECT 1 FROM spends WHERE coin_id=?",it.coin.coinId.hex()) { true }!=true
    }
    private fun held(d:SQLiteDatabase):ULong {
        val heldCoins=coins(d).filter {
        it.state in setOf(CoinState.AVAILABLE,CoinState.PREPARED,CoinState.SIGNING,CoinState.SIGNATURE_SAVED,
            CoinState.UNCERTAIN,CoinState.QUARANTINED)
        }.map { it.coin.output.amount }
        val pendingRefresh=mutableListOf<ULong>()
        d.rows("SELECT c.amount FROM settlement_queue s JOIN coins c ON c.id=s.coin_id WHERE s.kind='REFRESH' AND s.state='SIGNED_PENDING' AND c.state='SIGNED_PENDING'") { pendingRefresh.add(it.getString(0).toULong()) }
        return ProtocolSchema.checkedSum(heldCoins+pendingRefresh)
    }
    fun balance():ULong=db.write { d -> ProtocolSchema.checkedSum(available(d,trust()).map { it.coin.output.amount }) }
    fun listCoins():List<LocalCoin> = db.write { coins(it) }
    fun select(amount:ULong):CoinSelection?=db.write { d -> val t=trust(); CoinSelector.select(available(d,t),amount,policy(t).maxInputs) }
    fun proofFor(coinId:Bytes):ByteArray?=db.write { d -> d.one("SELECT proof FROM coins WHERE id=?",coinId.hex()) { it.getBlob(0) } }

    /** Includes outgoing no-change transactions, not just locally-held outputs. */
    fun settlementProofs():List<ByteArray> = db.write { d ->
        val result=mutableListOf<ByteArray>()
        d.rows("SELECT proof FROM coins") { result.add(it.getBlob(0)) }
        d.rows("SELECT t.bundle,o.signed_tx FROM outbox o JOIN transfers t ON t.id=o.tx_id") {
            result.add(historyWithTransaction(it.getBlob(0),it.getBlob(1)))
        }
        d.rows("SELECT bundle FROM conflict_packages") { result.add(it.getBlob(0)) }
        result
    }

    private fun insertCoin(d:SQLiteDatabase,coin:Coin,alias:String,proof:ByteArray,ancestors:Set<Bytes>) {
        require(coin.output.ownerWalletId==walletId && proof.size in 1..STORAGE_MAX_BYTES)
        requireLocalKey(alias,coin.output.ownerSpki)
        d.insertRow("coins","id" to coin.coinId.hex(),"origin" to coin.originId.hex(),
            "output_index" to coin.outputIndex.toString(),"amount" to coin.output.amount.toString(),
            "output" to encode(coin.output.toCbor()),"key_id" to ProtocolIds.keyId(coin.output.ownerSpki).hex(),
            "alias" to alias,"proof" to proof,"state" to CoinState.AVAILABLE.name)
        (ancestors+coin.coinId).forEach { d.insertRow("dependencies","coin_id" to coin.coinId.hex(),"ancestor" to it.hex()) }
    }

    /** Import issuer ISSUE only. Refresh needs its own durable online request flow. */
    fun importMint(bundle:ByteArray,coinId:Bytes,alias:String):Boolean=db.write { d ->
        val t=trust(); val p=policy(t)
        val graph=verifier.validateHistory(bundle,t)
        val coin=graph.coins.getValue(coinId)
        require(coinId !in graph.inputIds && walletId !in t.revokedWallets)
        val raw=ProtocolSchema.decode(Type.PROOF_BUNDLE,bundle,structuralLimits,storageLimits)
        require(raw[1].dict().values.isEmpty() && raw[0].dict().values.size==1)
        val mint=Mint.fromCbor(raw[0].dict().values.getValue(b(coin.originId)),structuralLimits)
        require(mint.body.kind==MintKind.ISSUE)
        require((graph.coins.keys+graph.inputIds).none { it in t.quarantinedCoins || locallyQuarantined(d,it) })
        require(coin.output.ownerWalletId==walletId)
        requireLocalKey(alias,coin.output.ownerSpki)
        if(d.one("SELECT 1 FROM coins WHERE id=?",coinId.hex()) { true }==true) return@write false
        require(d.one("SELECT 1 FROM spends WHERE coin_id=?",coinId.hex()) { true }!=true)
        require(ProtocolSchema.checkedSum(listOf(held(d),reserved(d,null),coin.output.amount))<=p.holdMax)
        insertCoin(d,coin,alias,bundle,graph.coins.keys+graph.inputIds)
        d.insertRow("payment_history_time","tx_id" to coinId.hex(),"direction" to "ISSUE","created_at" to System.currentTimeMillis())
        true
    }

    /** Register a locally-created offer and its independently derived original context. */
    fun registerOffer(expected:ExpectedPayment,alias:String):Bytes=db.write { d ->
        val ob=ProtocolSchema.validate(Type.OFFER_BODY,expected.localOfferBody)
        require(expected.receiverWalletId==walletId && ob[7].bytesValue()==walletId && ob[1].bytesValue()==networkId)
        require(ob[2].bytesValue()==sessionId(expected) && expected.receiverChallenge.size==32)
        requireLocalKey(alias,ob[5].bytesValue())
        val id=ProtocolIds.offerId(ob)
        require(d.one("SELECT 1 FROM transfers WHERE change_alias=?",alias) { true }!=true)
        require(d.one("SELECT 1 FROM settlement_queue WHERE target_alias=?",alias) { true }!=true)
        require(d.one("SELECT 1 FROM coins WHERE alias=?",alias) { true }!=true ||
            d.one("SELECT 1 FROM offers WHERE id=? AND alias=?",id.hex(),alias) { true }==true)
        val encoded=expectedBytes(expected)
        val old=d.one("SELECT expected,alias FROM offers WHERE id=?",id.hex()) { it.getBlob(0) to it.getString(1) }
        if(old==null) d.insertRow("offers","id" to id.hex(),"expected" to encoded,"alias" to alias)
        else require(old.first.contentEquals(encoded) && old.second==alias)
        id
    }

    private data class Offer(val expected:ExpectedPayment,val alias:String,val bound:Bytes?)
    private fun offer(d:SQLiteDatabase,id:Bytes):Offer=d.one("SELECT expected,alias,bound_tx FROM offers WHERE id=?",id.hex()) {
        Offer(expectedFrom(it.getBlob(0)),it.getString(1),if(it.isNull(2)) null else it.getString(2).idBytes())
    } ?: error("Unknown local offer")
    private fun reserved(d:SQLiteDatabase,except:Bytes?):ULong {
        val amounts=mutableListOf<ULong>()
        val now=System.currentTimeMillis()
        d.rows("SELECT tx_id,amount,expires FROM prepared WHERE state='RESERVED'") { c ->
            if(c.getString(0)!=except?.hex() && c.getLong(2)>now) amounts.add(c.getString(1).toULong())
        }
        return ProtocolSchema.checkedSum(amounts)
    }
    private fun spends(d:SQLiteDatabase):Map<Bytes,SignedSpend> {
        val result=mutableMapOf<Bytes,SignedSpend>()
        d.rows("SELECT coin_id,tx_id,body,witness FROM spends") { c ->
            val id=c.getString(0).idBytes()
            result[id]=SignedSpend(id,c.getString(1).idBytes(),decode(c.getBlob(2)),Bytes.of(c.getBlob(3)))
        }
        return result
    }
    private fun recordSpends(d:SQLiteDatabase,graph:VerifiedGraph) {
        graph.signedSpends.forEach { s ->
            val existing=d.one("SELECT tx_id FROM spends WHERE coin_id=?",s.coinId.hex()) { it.getString(0) }
            if(existing==null) d.insertRow("spends","coin_id" to s.coinId.hex(),"tx_id" to s.txId.hex(),
                "body" to encode(s.body),"witness" to s.witness.copy())
            else require(existing==s.txId.hex())
            d.setState("coins","SPENT_KNOWN","id=? AND state IN (\'AVAILABLE\',\'QUARANTINED\')",s.coinId.hex())
        }
    }
    /** Conflict rows commit independently of rejection: no exception is thrown after insertion. */
    private fun conflicts(d:SQLiteDatabase,evidence:List<SpendConflict>,bundle:ByteArray?=null) {
        if(bundle!=null) {
            require(bundle.size in 1..STORAGE_MAX_BYTES)
            val hash=Bytes.of(Ecdsa.sha256(bundle))
            d.insertWithOnConflict("conflict_packages",null,values("hash" to hash.hex(),"bundle" to bundle),SQLiteDatabase.CONFLICT_IGNORE)
        }
        evidence.forEach { c ->
            val (a,z)=listOf(c.first,c.second).sortedBy { it.txId }
            require(a.coinId==z.coinId && a.txId!=z.txId)
            d.insertWithOnConflict("conflicts",null,values("coin_id" to a.coinId.hex(),"tx_a" to a.txId.hex(),"tx_b" to z.txId.hex(),
                "body_a" to encode(a.body),"witness_a" to a.witness.copy(),"body_b" to encode(z.body),"witness_b" to z.witness.copy()),SQLiteDatabase.CONFLICT_IGNORE)
            d.insertWithOnConflict("quarantine",null,values("coin_id" to a.coinId.hex()),SQLiteDatabase.CONFLICT_IGNORE)
            d.execSQL("UPDATE coins SET state='QUARANTINED' WHERE state='AVAILABLE' AND id IN (SELECT coin_id FROM dependencies WHERE ancestor=?)",arrayOf(a.coinId.hex()))
        }
    }
    private fun locallyQuarantined(d:SQLiteDatabase,id:Bytes)=
        d.one("SELECT 1 FROM quarantine WHERE coin_id=?",id.hex()) { true }==true
    private fun acceptance(d:SQLiteDatabase,graph:VerifiedGraph,t:ProofTrust,o:Offer,fullSize:Int):AcceptanceResult {
        val localIds=coins(d).map { it.coin.coinId }.toSet()
        if((graph.coins.keys+graph.inputIds).any { id -> locallyQuarantined(d,id) })
            return AcceptanceResult.Rejected("Locally quarantined ancestry")
        return verifier.checkCurrentAcceptance(graph,t,LocalAcceptanceState(held(d),reserved(d,graph.txId),localIds,
            o.bound,keyMatches(o.alias,graph.receiverCoin!!.output.ownerSpki),spends(d)),fullSize)
    }
    private fun signedReceipt(bundle:ByteArray,body:TxBody,e:ExpectedPayment,sign:(ByteArray)->ByteArray):ByteArray {
        val id=ProtocolIds.txId(body,structuralLimits)
        val rb=record(uint(1),b(networkId),e.originalSession,b(id),b(ProtocolIds.coinId(id,0uL)),
            b(body.offerId),b(e.peerWalletId),b(e.receiverWalletId))
        val msg=ProtocolIds.readyMessage(rb)
        val sig=sign(msg)
        val raw=decode(bundle)
        val cert=raw[6].dict().values.getValue(b(walletId)).dict()
        require(Ecdsa.verify(cert[2].bytesValue().copy(),msg,sig))
        return encode(record(rb,bytes(sig)))
    }
    /** Persist preparation and reserve capacity before returning signed READY.
     * fullEnvelopeUpperBound must come from local transport serialization with worst-case DER witnesses.
     */
    fun prepareIncoming(bundle:ByteArray,bodyBytes:ByteArray,fullEnvelopeUpperBound:Int,ttlMillis:Long,
                        signReady:(ByteArray)->ByteArray):ByteArray?=db.write { d ->
        require(ttlMillis in 1..300_000L)
        val body=txBody(bodyBytes); val id=ProtocolIds.txId(body,structuralLimits); val o=offer(d,body.offerId)
        val t=trust(); policy(t)
        val graph=try { verifier.prepare(bundle,bodyBytes,o.expected,t) }
            catch(c:GraphConflict) { conflicts(d,c.conflicts,bundle); return@write null }
        val existing=d.one("SELECT body,bundle,ready FROM prepared WHERE tx_id=?",id.hex()) {
            Triple(it.getBlob(0),it.getBlob(1),it.getBlob(2)) }
        if(existing!=null) require(existing.first.contentEquals(bodyBytes) && existing.second.contentEquals(bundle))
        val size=fullEnvelopeUpperBound
        require(size.toLong()>=minimumFinalBytes(bundle,body,o.expected)) { "Incomplete full envelope bound" }
        when(val result=acceptance(d,graph,t,o,size)) {
            is AcceptanceResult.Conflict -> { conflicts(d,result.evidence,bundle); return@write null }
            is AcceptanceResult.Rejected -> return@write null
            AcceptanceResult.Allowed -> Unit
        }
        val receipt=existing?.third?:signedReceipt(bundle,body,o.expected,signReady)
        val expires=System.currentTimeMillis()+ttlMillis
        if(existing==null) d.insertRow("prepared","tx_id" to id.hex(),"offer_id" to body.offerId.hex(),"body" to bodyBytes,
            "bundle" to bundle,"ready" to receipt,"amount" to graph.receiverCoin!!.output.amount.toString(),
            "expires" to expires,"state" to "RESERVED")
        else d.update("prepared",values("expires" to expires,"state" to "RESERVED"),"tx_id=?",arrayOf(id.hex()))
        d.update("offers",values("bound_tx" to id.hex()),"id=?",arrayOf(body.offerId.hex()))
        receipt
    }

    /** Session authentication, original/resume tuple and framing are transport responsibilities.
     * The exact locally stored READY is required; replay from inbox never re-credits.
     */
    fun acceptIncoming(signed:ByteArray,peer:Bytes,originalSession:Bytes,fullEnvelopeBytes:Int):ReceiveResult=db.write { d ->
        val transaction=tx(signed); val id=ProtocolIds.txId(transaction.body,structuralLimits)
        val o=offer(d,transaction.body.offerId)
        require(o.expected.peerWalletId==peer && sessionId(o.expected)==originalSession)
        val inbox=d.one("SELECT coin_id,session_id,peer FROM inbox WHERE tx_id=?",id.hex()) {
            AcceptedPayment(id,it.getString(0).idBytes(),it.getString(1).idBytes(),it.getString(2).idBytes())
        }
        if(inbox!=null) {
            require(inbox.peer==peer && inbox.originalSessionId==originalSession)
            return@write ReceiveResult.Accepted(inbox,true)
        }
        val prepared=d.one("SELECT body,bundle,ready FROM prepared WHERE tx_id=?",id.hex()) {
            Triple(it.getBlob(0),it.getBlob(1),it.getBlob(2))
        } ?: return@write ReceiveResult.Rejected("NEED_PACKAGE")
        require(encode(transaction.body.toCbor(structuralLimits)).contentEquals(prepared.first))
        val t=trust(); policy(t)
        val graph=try { verifier.finalizePayment(prepared.second,signed,prepared.third,o.expected,t) }
            catch(c:GraphConflict) { conflicts(d,c.conflicts,historyWithTransaction(prepared.second,signed)); return@write ReceiveResult.Conflict(c.conflicts.size) }
        when(val result=acceptance(d,graph,t,o,fullEnvelopeBytes)) {
            is AcceptanceResult.Rejected -> return@write ReceiveResult.Rejected(result.reason)
            is AcceptanceResult.Conflict -> { conflicts(d,result.evidence,historyWithTransaction(prepared.second,signed)); return@write ReceiveResult.Conflict(result.evidence.size) }
            AcceptanceResult.Allowed -> Unit
        }
        val coin=graph.receiverCoin!!
        insertCoin(d,coin,o.alias,historyWithTransaction(prepared.second,signed),graph.coins.keys+graph.inputIds)
        recordSpends(d,graph)
        d.insertRow("inbox","tx_id" to id.hex(),"coin_id" to coin.coinId.hex(),"offer_id" to transaction.body.offerId.hex(),
            "session_id" to originalSession.hex(),"peer" to peer.hex())
        d.setState("prepared","ACCEPTED","tx_id=?",id.hex())
        ReceiveResult.Accepted(AcceptedPayment(id,coin.coinId,originalSession,peer),false)
    }

    /** Full authenticated replay; original offer/alias must still exist.
     * Reconstruct a missing prepared record only after validating the signed READY and graph.
     */
    fun acceptReplay(bundle:ByteArray,signed:ByteArray,ready:ByteArray,peer:Bytes,originalSession:Bytes,
                     fullEnvelopeBytes:Int):ReceiveResult=db.write { d ->
        val transaction=tx(signed);val id=ProtocolIds.txId(transaction.body,structuralLimits)
        val o=offer(d,transaction.body.offerId)
        require(o.expected.peerWalletId==peer && sessionId(o.expected)==originalSession)
        val old=acceptedForResume(id,ProtocolIds.coinId(id,0uL),peer,originalSession)
        if(old!=null) return@write ReceiveResult.Accepted(old,true)
        val existing=d.one("SELECT bundle,ready FROM prepared WHERE tx_id=?",id.hex()) {
            it.getBlob(0) to it.getBlob(1)
        }
        if(existing!=null) {
            require(existing.first.contentEquals(bundle) && existing.second.contentEquals(ready))
        } else {
            val t=trust();policy(t)
            val graph=try { verifier.finalizePayment(bundle,signed,ready,o.expected,t) }
                catch(c:GraphConflict) { conflicts(d,c.conflicts,historyWithTransaction(bundle,signed));return@write ReceiveResult.Conflict(c.conflicts.size) }
            when(val result=acceptance(d,graph,t,o,fullEnvelopeBytes)) {
                is AcceptanceResult.Rejected -> return@write ReceiveResult.Rejected(result.reason)
                is AcceptanceResult.Conflict -> { conflicts(d,result.evidence,historyWithTransaction(bundle,signed));return@write ReceiveResult.Conflict(result.evidence.size) }
                AcceptanceResult.Allowed -> Unit
            }
            d.insertRow("prepared","tx_id" to id.hex(),"offer_id" to transaction.body.offerId.hex(),
                "body" to encode(transaction.body.toCbor(structuralLimits)),"bundle" to bundle,"ready" to ready,
                "amount" to graph.receiverCoin!!.output.amount.toString(),"expires" to 0L,"state" to "EXPIRED")
            d.update("offers",values("bound_tx" to id.hex()),"id=?",arrayOf(transaction.body.offerId.hex()))
        }
        acceptIncoming(signed,peer,originalSession,fullEnvelopeBytes)
    }

    /** Short authenticated RESUME can recover an existing ACK without revalidating the old graph. */
    fun acceptedForResume(txId:Bytes,coinId:Bytes,peer:Bytes,originalSession:Bytes):AcceptedPayment?=db.write { d ->
        val rec=d.one("SELECT coin_id,session_id,peer FROM inbox WHERE tx_id=?",txId.hex()) {
            AcceptedPayment(txId,it.getString(0).idBytes(),it.getString(1).idBytes(),it.getString(2).idBytes())
        } ?: return@write null
        require(rec.coinId==coinId && rec.peer==peer && rec.originalSessionId==originalSession)
        rec
    }
    fun conflictEvidence():List<SpendConflict> = db.write { d ->
        val result=mutableListOf<SpendConflict>()
        d.rows("SELECT coin_id,tx_a,tx_b,body_a,witness_a,body_b,witness_b FROM conflicts WHERE reported=0") { c ->
            val id=c.getString(0).idBytes()
            result.add(SpendConflict(SignedSpend(id,c.getString(1).idBytes(),decode(c.getBlob(3)),Bytes.of(c.getBlob(4))),
                SignedSpend(id,c.getString(2).idBytes(),decode(c.getBlob(5)),Bytes.of(c.getBlob(6)))))
        }
        result
    }
    /** Release capacity only, never release the offer-to-transaction binding. */
    /** A local record for explicit, authenticated delivery retry, including ACK-only recovery. */
    data class IncomingRecovery(val txId:Bytes,val amount:ULong,val accepted:Boolean)

    fun incomingRecoveries():List<IncomingRecovery> = db.write { d ->
        val result=mutableListOf<IncomingRecovery>()
        d.rows("SELECT p.tx_id,p.amount FROM prepared p LEFT JOIN inbox i ON i.tx_id=p.tx_id WHERE i.tx_id IS NULL ORDER BY p.tx_id") { c ->
            result.add(IncomingRecovery(c.getString(0).idBytes(),c.getString(1).toULong(),false))
        }
        // A retained bound offer can recover a missing prepared record, without allowing an arbitrary tx.
        d.rows("SELECT o.bound_tx,o.expected FROM offers o LEFT JOIN prepared p ON p.tx_id=o.bound_tx LEFT JOIN inbox i ON i.tx_id=o.bound_tx WHERE o.bound_tx IS NOT NULL AND p.tx_id IS NULL AND i.tx_id IS NULL") { c ->
            val expected=expectedFrom(c.getBlob(1))
            result.add(IncomingRecovery(c.getString(0).idBytes(),expected.localOfferBody[3].uintValue(),false))
        }
        // Already accepted payments may still need a retransmitted ACK. Not pending credits.
        d.rows("SELECT i.tx_id,c.amount FROM inbox i JOIN coins c ON c.id=i.coin_id ORDER BY i.tx_id") { c ->
            result.add(IncomingRecovery(c.getString(0).idBytes(),c.getString(1).toULong(),true))
        }
        result
    }

    /** Local transaction journal, not a reconstruction from the current UTXO balance. */
    data class PaymentHistoryRow(val txId:Bytes,val amount:ULong,val incoming:Boolean,val state:String,
                                 val peer:String,val recordedAt:Long?,val kind:String="PAYMENT")

    fun paymentHistory():List<PaymentHistoryRow> = db.write { d ->
        val result=mutableListOf<PaymentHistoryRow>()
        d.rows("SELECT t.id,t.body,t.state,t.peer,h.created_at FROM transfers t LEFT JOIN payment_history_time h ON h.tx_id=t.id AND h.direction='OUT'") { c ->
            result.add(PaymentHistoryRow(c.getString(0).idBytes(),txBody(c.getBlob(1)).outputs.first().amount,
                false,c.getString(2),c.getString(3),if(c.isNull(4))null else c.getLong(4)))
        }
        d.rows("SELECT i.tx_id,c.amount,c.state,i.peer,h.created_at FROM inbox i JOIN coins c ON c.id=i.coin_id LEFT JOIN payment_history_time h ON h.tx_id=i.tx_id AND h.direction='IN'") { c ->
            result.add(PaymentHistoryRow(c.getString(0).idBytes(),c.getString(1).toULong(),true,
                if(c.getString(2)=="QUARANTINED")"QUARANTINED" else "ACCEPTED",c.getString(3),
                if(c.isNull(4))null else c.getLong(4)))
        }
        // New emissions are timestamped on import; old ISSUE coins can be identified from their own persisted origin.
        d.rows("SELECT c.id,c.origin,c.amount,c.proof,c.state,h.created_at FROM coins c LEFT JOIN payment_history_time h ON h.tx_id=c.id AND h.direction='ISSUE'") { c ->
            val issued=runCatching {
                val mint=decode(c.getBlob(3))[0].dict().values[b(c.getString(1).idBytes())]
                mint!=null && Mint.fromCbor(mint,structuralLimits).body.kind==MintKind.ISSUE
            }.getOrDefault(false)
            if(issued)result.add(PaymentHistoryRow(c.getString(0).idBytes(),c.getString(2).toULong(),true,
                if(c.getString(4)=="QUARANTINED")"QUARANTINED" else "ACCEPTED","Emitent",
                if(c.isNull(5))null else c.getLong(5),"ISSUE"))
        }
        d.rows("SELECT q.id,q.kind,q.state,c.amount,h.created_at FROM settlement_queue q JOIN coins c ON c.id=q.coin_id LEFT JOIN payment_history_time h ON h.tx_id=q.id AND h.direction=q.kind") { c ->
            result.add(PaymentHistoryRow(c.getString(0).idBytes(),c.getString(3).toULong(),false,
                c.getString(2),"Emitent",if(c.isNull(4))null else c.getLong(4),c.getString(1)))
        }
        result.sortedWith(compareByDescending<PaymentHistoryRow>{it.recordedAt?:Long.MIN_VALUE}.thenBy{it.txId.hex()})
    }

    fun expireReservations():Int=db.write { d ->
        d.update("prepared",values("state" to "EXPIRED"),"state='RESERVED' AND expires<=?",arrayOf(System.currentTimeMillis().toString()))
    }

    /** Sender: lock the exact verified transaction and receipt before any hardware signing. */
    fun prepareOutgoing(bundle:ByteArray,bodyBytes:ByteArray,ready:ByteArray,
                        expected:ExpectedPayment,changeAlias:String?,fullEnvelopeUpperBound:Int):Bytes=db.write { d ->
        val t=trust(); val p=policy(t)
        val body=txBody(bodyBytes); val id=ProtocolIds.txId(body,structuralLimits)
        require(expected.peerWalletId==walletId && expected.receiverWalletId!=walletId)
        val graph=verifier.prepare(bundle,bodyBytes,expected,t)
        require(graph.payer==walletId && graph.receiver !in t.revokedWallets && walletId !in t.revokedWallets)
        require((graph.coins.keys+graph.inputIds).none { it in t.quarantinedCoins || locallyQuarantined(d,it) })
        val known=spends(d)
        require(graph.signedSpends.none { known[it.coinId]?.txId?.let { prior -> prior!=it.txId }==true })
        val existing=d.one("SELECT body,bundle,ready,expected,change_alias FROM transfers WHERE id=?",id.hex()) { c ->
            listOf(c.getBlob(0),c.getBlob(1),c.getBlob(2),c.getBlob(3),
                if(c.isNull(4)) ByteArray(0) else c.getString(4).toByteArray())
        }
        if(existing!=null) {
            require(existing[0].contentEquals(bodyBytes)&&existing[1].contentEquals(bundle)&&existing[2].contentEquals(ready)&&
                existing[3].contentEquals(expectedBytes(expected))&&existing[4].contentEquals(changeAlias?.toByteArray()?:ByteArray(0)))
            return@write id
        }
        val receipt=ProtocolSchema.decode(Type.READY_RECEIPT,ready,structuralLimits,storageLimits)
        val rb=receipt[0].dict()
        require(rb[1].bytesValue()==networkId && rb[2]==expected.originalSession && rb[3].bytesValue()==id &&
            rb[4].bytesValue()==ProtocolIds.coinId(id,0uL) && rb[5].bytesValue()==body.offerId &&
            rb[6].bytesValue()==walletId && rb[7].bytesValue()==expected.receiverWalletId)
        val cert=decode(bundle)[6].dict().values.getValue(b(expected.receiverWalletId)).dict()
        require(Ecdsa.verify(cert[2].bytesValue().copy(),ProtocolIds.readyMessage(rb),receipt[1].bytesValue().copy()))
        require(fullEnvelopeUpperBound.toLong()>=minimumFinalBytes(bundle,body,expected) && fullEnvelopeUpperBound<=p.maxBundleBytes)
        val local=available(d,t).associateBy { it.coin.coinId }
        body.inputs.forEach { input ->
            require(local[input]?.coin==graph.coins[input] && local.containsKey(input))
            require(d.one("SELECT 1 FROM spends WHERE coin_id=?",input.hex()) { true }!=true)
        }
        require((body.outputs.size==2)==(changeAlias!=null))
        if(changeAlias!=null) {
            requireLocalKey(changeAlias,body.outputs[1].ownerSpki)
            require(d.one("SELECT 1 FROM coins WHERE alias=?",changeAlias) { true }!=true)
            require(d.one("SELECT 1 FROM offers WHERE alias=?",changeAlias) { true }!=true)
            require(d.one("SELECT 1 FROM settlement_queue WHERE target_alias=?",changeAlias) { true }!=true)
        }
        d.insertRow("transfers","id" to id.hex(),"body" to bodyBytes,"bundle" to bundle,"ready" to ready,
            "expected" to expectedBytes(expected),"change_alias" to changeAlias,"peer" to expected.receiverWalletId.hex(),"state" to "PREPARED")
        body.inputs.forEach { input ->
            d.insertRow("transfer_inputs","tx_id" to id.hex(),"coin_id" to input.hex(),"state" to "PREPARED")
            check(d.update("coins",values("state" to "PREPARED","tx_id" to id.hex()),"id=? AND state='AVAILABLE'",arrayOf(input.hex()))==1)
        }
        id
    }
    /** Existing immutable intents only; uncertain and lost inputs are never re-signed. */
    fun resumableTransfers():List<SigningPlan> = db.write { d ->
        val result=mutableListOf<SigningPlan>()
        d.rows("SELECT id,body,bundle,peer FROM transfers WHERE state IN ('PREPARED','SIGNING') ORDER BY id") { row ->
            val id=row.getString(0).idBytes()
            val body=txBody(row.getBlob(1))
            val peer=row.getString(3).idBytes()
            val cert=decode(row.getBlob(2))[6].dict().values.getValue(b(peer)).dict()
            val inputs=mutableListOf<Bytes>()
            var valid=true
            d.rows("SELECT coin_id,state FROM transfer_inputs WHERE tx_id=? ORDER BY coin_id",id.hex()) { c ->
                when(c.getString(1)) {
                    "PREPARED"->inputs.add(c.getString(0).idBytes())
                    "SIGNATURE_SAVED"->Unit
                    else->valid=false
                }
            }
            if(valid)result.add(SigningPlan(id,body.outputs.first().amount,cert[4].textValue(),inputs))
        }
        result
    }

    /** No new hardware operation until this durable transition has committed. */
    fun beginSigning(txId:Bytes,coinId:Bytes):SigningTicket=db.write { d ->
        val t=trust(); policy(t)
        require(walletId !in t.revokedWallets && !quarantined(d,coinId,t))
        require(d.one("SELECT 1 FROM spends WHERE coin_id=?",coinId.hex()) { true }!=true)
        require(d.one("SELECT 1 FROM transfer_inputs WHERE tx_id=? AND state=\'SIGNING\'",txId.hex()) { true }!=true)
        val transfer=d.one("SELECT peer,state FROM transfers WHERE id=?",txId.hex()) { it.getString(0).idBytes() to it.getString(1) }
            ?: error("Unknown transfer")
        require(transfer.first !in t.revokedWallets && transfer.second in setOf("PREPARED","SIGNING"))
        val prepared=d.one("SELECT body,bundle,expected,ready FROM transfers WHERE id=?",txId.hex()) {
            listOf(it.getBlob(0),it.getBlob(1),it.getBlob(2),it.getBlob(3))
        } ?: error("Missing immutable intent")
        val graph=verifier.verifyPreparedIntent(prepared[1],prepared[0],prepared[3],expectedFrom(prepared[2]),t)
        require(graph.txId==txId && graph.payer==walletId)
        require((graph.coins.keys+graph.inputIds).none { it in t.quarantinedCoins || locallyQuarantined(d,it) })
        val known=spends(d)
        require(graph.signedSpends.none { known[it.coinId]?.txId?.let { prior -> prior!=it.txId }==true })
        val local=coins(d).single { it.coin.coinId==coinId }
        requireLocalKey(local.alias,local.coin.output.ownerSpki)
        check(d.setState("transfer_inputs","SIGNING","tx_id=? AND coin_id=? AND state='PREPARED'",txId.hex(),coinId.hex())==1)
        check(d.setState("coins","SIGNING","id=? AND tx_id=? AND state='PREPARED'",coinId.hex(),txId.hex())==1)
        d.setState("transfers","SIGNING","id=?",txId.hex())
        SigningTicket(txId,coinId,local.alias)
    }
    /** Persist each exact signature independently, before the next key is touched. */
    fun saveSignature(ticket:SigningTicket,signature:ByteArray)=db.write { d ->
        val local=coins(d).single { it.coin.coinId==ticket.coinId }
        require(local.alias==ticket.alias)
        require(Ecdsa.verify(local.coin.output.ownerSpki.copy(),ProtocolIds.spendMessage(ticket.txId,ticket.coinId),signature))
        check(d.update("transfer_inputs",values("state" to "SIGNATURE_SAVED","witness" to signature),
            "tx_id=? AND coin_id=? AND state IN ('SIGNING','UNCERTAIN')",arrayOf(ticket.txId.hex(),ticket.coinId.hex()))==1)
        check(d.setState("coins","SIGNATURE_SAVED","id=? AND tx_id=? AND state IN ('SIGNING','UNCERTAIN')",ticket.coinId.hex(),ticket.txId.hex())==1)
        if(d.one("SELECT 1 FROM transfer_inputs WHERE tx_id=? AND state IN ('UNCERTAIN','LOST')",ticket.txId.hex()) { true }!=true)
            d.setState("transfers","SIGNING","id=?",ticket.txId.hex())
        Unit
    }
    fun signingFailed(ticket:SigningTicket,lost:Boolean=false)=db.write { d ->
        val state=if(lost) "LOST" else "UNCERTAIN"
        check(d.setState("transfer_inputs",state,"tx_id=? AND coin_id=? AND state='SIGNING'",ticket.txId.hex(),ticket.coinId.hex())==1)
        check(d.setState("coins",state,"id=? AND tx_id=? AND state='SIGNING'",ticket.coinId.hex(),ticket.txId.hex())==1)
        d.setState("transfers",state,"id=?",ticket.txId.hex())
    }
    /** Only call once at startup, with no in-flight signer. Never unlock uncertain coins. */
    fun recoverInterruptedSigning()=db.write { d ->
        d.execSQL("UPDATE transfers SET state='UNCERTAIN' WHERE id IN (SELECT tx_id FROM transfer_inputs WHERE state='SIGNING')")
        d.execSQL("UPDATE settlement_queue SET state='UNCERTAIN' WHERE state='SIGNING'")
        d.execSQL("UPDATE coins SET state='UNCERTAIN' WHERE state='SIGNING'")
        d.execSQL("UPDATE transfer_inputs SET state='UNCERTAIN' WHERE state='SIGNING'")
    }
    /** Cancellation only before any hardware signing. A cancelled tx ID cannot be reused. */
    fun cancelUnsigned(txId:Bytes):Boolean=db.write { d ->
        if(d.one("SELECT state FROM transfers WHERE id=?",txId.hex()) { it.getString(0) }!="PREPARED" ||
            d.one("SELECT 1 FROM transfer_inputs WHERE tx_id=? AND state<>'PREPARED' LIMIT 1",txId.hex()) { true }==true) return@write false
        d.update("coins",values("state" to "AVAILABLE","tx_id" to null),"tx_id=? AND state='PREPARED'",arrayOf(txId.hex()))
        d.setState("transfer_inputs","CANCELLED","tx_id=?",txId.hex())
        d.setState("transfers","CANCELLED","id=?",txId.hex())
        true
    }
    /** A lost input makes the whole intent unfinishable. Release only never-attempted inputs. */
    fun abandonLost(txId:Bytes):Boolean=db.write { d ->
        if(d.one("SELECT 1 FROM transfer_inputs WHERE tx_id=? AND state=\'LOST\'",txId.hex()) { true }!=true ||
            d.one("SELECT 1 FROM transfer_inputs WHERE tx_id=? AND state=\'SIGNING\'",txId.hex()) { true }==true) return@write false
        d.update("coins",values("state" to "AVAILABLE","tx_id" to null),"tx_id=? AND state=\'PREPARED\'",arrayOf(txId.hex()))
        d.setState("coins","LOST","tx_id=? AND state IN (\'SIGNATURE_SAVED\',\'UNCERTAIN\')",txId.hex())
        d.setState("transfer_inputs","CANCELLED","tx_id=? AND state=\'PREPARED\'",txId.hex())
        d.setState("transfer_inputs","LOST","tx_id=? AND state IN (\'SIGNATURE_SAVED\',\'UNCERTAIN\')",txId.hex())
        d.setState("transfers","LOST","id=?",txId.hex())
        true
    }
    /** Assemble only the stored witnesses, verify FINAL, atomically persist outbox and change. */
    fun commitSigned(txId:Bytes):PendingDelivery?=db.write { d ->
        pending(d,txId)?.let { return@write it }
        val row=d.one("SELECT body,bundle,ready,expected,change_alias FROM transfers WHERE id=?",txId.hex()) { c ->
            Outgoing(c.getBlob(0),c.getBlob(1),c.getBlob(2),expectedFrom(c.getBlob(3)),if(c.isNull(4)) null else c.getString(4))
        } ?: error("Unknown transfer")
        val body=txBody(row.body)
        val witnesses=mutableListOf<Witness>()
        d.rows("SELECT coin_id,witness,state FROM transfer_inputs WHERE tx_id=? ORDER BY coin_id",txId.hex()) { c ->
            require(c.getString(2)=="SIGNATURE_SAVED" && !c.isNull(1))
            witnesses.add(Witness(c.getString(0).idBytes(),Bytes.of(c.getBlob(1))))
        }
        val signed=encode(Transaction(body,witnesses).toCbor(structuralLimits))
        val t=trust(); policy(t)
        val graph=try { verifier.finalizePayment(row.bundle,signed,row.ready,row.expected,t) }
            catch(c:GraphConflict) { conflicts(d,c.conflicts,historyWithTransaction(row.bundle,signed)); return@write null }
        val known=spends(d)
        val found=graph.signedSpends.mapNotNull { spend -> known[spend.coinId]?.takeIf { it.txId!=spend.txId }?.let { SpendConflict(it,spend) } }
        if(found.isNotEmpty()) { conflicts(d,found,historyWithTransaction(row.bundle,signed)); return@write null }
        if(body.outputs.size==2) {
            val change=graph.coins.getValue(ProtocolIds.coinId(txId,1uL))
            insertCoin(d,change,requireNotNull(row.changeAlias),historyWithTransaction(row.bundle,signed),graph.coins.keys+graph.inputIds)
        }
        recordSpends(d,graph)
        d.insertRow("outbox","tx_id" to txId.hex(),"signed_tx" to signed,"state" to "SIGNED_PENDING")
        d.setState("coins","SIGNED_PENDING","tx_id=? AND state='SIGNATURE_SAVED'",txId.hex())
        d.setState("transfer_inputs","SIGNED_PENDING","tx_id=?",txId.hex())
        d.setState("transfers","SIGNED_PENDING","id=?",txId.hex())
        requireNotNull(pending(d,txId))
    }
    private data class Outgoing(val body:ByteArray,val bundle:ByteArray,val ready:ByteArray,val expected:ExpectedPayment,val changeAlias:String?)
    private fun pending(d:SQLiteDatabase,id:Bytes):PendingDelivery?=d.one(
        "SELECT o.signed_tx,t.bundle,t.ready,t.expected,t.peer FROM outbox o JOIN transfers t ON t.id=o.tx_id WHERE o.tx_id=? AND o.state='SIGNED_PENDING'",id.hex()) { c ->
        PendingDelivery(id,Bytes.of(c.getBlob(0)),Bytes.of(c.getBlob(1)),Bytes.of(c.getBlob(2)),sessionId(expectedFrom(c.getBlob(3))),c.getString(4).idBytes())
    }
    fun pendingDeliveries():List<PendingDelivery> = db.write { d ->
        val ids=mutableListOf<Bytes>(); d.rows("SELECT tx_id FROM outbox WHERE state='SIGNED_PENDING' ORDER BY tx_id") { ids.add(it.getString(0).idBytes()) }
        ids.map { requireNotNull(pending(d,it)) }
    }
    /** ACK must be bound to the authenticated current session and correct receiver wallet. */
    fun acknowledge(txId:Bytes,currentSession:Bytes,peer:Bytes,signature:ByteArray):Boolean=db.write { d ->
        val row=pending(d,txId)?:return@write false
        require(row.peer==peer)
        val cert=decode(row.ancestorBundle.copy())[6].dict().values.getValue(b(peer)).dict()
        require(Ecdsa.verify(cert[2].bytesValue().copy(),ProtocolIds.ackMessage(currentSession,txId,ProtocolIds.coinId(txId,0uL)),signature))
        d.setState("outbox","DELIVERED","tx_id=?",txId.hex())
        d.setState("coins","DELIVERED","tx_id=? AND state='SIGNED_PENDING'",txId.hex())
        d.setState("transfer_inputs","DELIVERED","tx_id=?",txId.hex())
        d.setState("transfers","DELIVERED","id=?",txId.hex())
        true
    }
    private fun online(d:SQLiteDatabase,id:Bytes):OnlineIntent=d.one(
        "SELECT coin_id,kind,body,target_alias,target_bundle,signature,state FROM settlement_queue WHERE id=?",id.hex()) { c ->
        OnlineIntent(id,c.getString(0).idBytes(),OnlineKind.valueOf(c.getString(1)),Bytes.of(c.getBlob(2)),
            if(c.isNull(3))null else c.getString(3),if(c.isNull(4))null else Bytes.of(c.getBlob(4)),
            if(c.isNull(5))null else Bytes.of(c.getBlob(5)),c.getString(6))
    } ?: error("Unknown online intent")
    fun onlineIntents():List<OnlineIntent> = db.write { d ->
        val ids=mutableListOf<Bytes>()
        d.rows("SELECT id FROM settlement_queue ORDER BY id"){ids.add(it.getString(0).idBytes())}
        ids.map { online(d,it) }
    }
    private fun verifyOnline(d:SQLiteDatabase,intent:OnlineIntent,t:ProofTrust,coin:LocalCoin) {
        require(coin.coin.coinId==intent.coinId && !quarantined(d,intent.coinId,t) && walletId !in t.revokedWallets)
        val history=d.one("SELECT proof FROM coins WHERE id=?",intent.coinId.hex()) { it.getBlob(0) }?:error("Missing history")
        val verified=verifier.validateStoredHistory(history,t)
        require(verified.coins[intent.coinId]==coin.coin && intent.coinId !in verified.inputIds)
        val body=decode(intent.body.copy())
        require(body[1].bytesValue()==networkId && body[2].bytesValue()==intent.coinId)
        if(intent.kind==OnlineKind.REDEEM) {
            ProtocolSchema.validate(Type.REDEEM_BODY,body)
            require(body[3].bytesValue()==walletId && ProtocolIds.redeemId(body)==intent.id)
            require(intent.targetAlias==null && intent.targetBundle==null)
        } else {
            ProtocolSchema.validate(Type.REFRESH_BODY,body,structuralLimits)
            require(ProtocolIds.refreshId(body,structuralLimits)==intent.id)
            val proof=KeyProof.fromCbor(body[4],structuralLimits)
            require(proof.spki==body[3].bytesValue())
            requireLocalKey(requireNotNull(intent.targetAlias),proof.spki)
            val fragment=ProtocolSchema.decode(Type.PROOF_BUNDLE,requireNotNull(intent.targetBundle).copy(),structuralLimits,storageLimits)
            val pid=ProtocolIds.proofId(body[4],structuralLimits)
            require(fragment[3].dict().values.getValue(b(pid))==body[4] &&
                fragment[5].dict().values.getValue(b(pid))==body[5])
            val chain=proof.chain.map { hash ->
                val der=fragment[4].dict().values.getValue(b(hash)).bytesValue()
                require(ProtocolIds.certHash(der)==hash);der.copy()
            }
            require(chain.size<=policy(t).maxCertsPerProof)
            val expected=Bytes.of(Ecdsa.sha256(CborCodec.encode(Cbor.Arr(listOf(Cbor.Text("OTC/REFRESH-KEY/v1"),
                b(networkId),b(intent.coinId),body[6])))))
            require(proof.challenge==expected)
            AttestationVerifier(t.attestationPolicy).verify(KeyAttestation(proof.spki.copy(),chain,proof.challenge.copy()),
                expected.copy(),ProofAge.NEW_KEY)
            val binding=body[5].dict(); val bindingBody=binding[0].dict()
            require(bindingBody[1].bytesValue()==networkId && bindingBody[2].bytesValue()==proof.spki &&
                bindingBody[3].bytesValue()==pid && bindingBody[4].bytesValue()==walletId && bindingBody[5].bytesValue()==expected)
            val cert=fragment[6].dict().values.getValue(b(walletId)).dict()
            require(WalletCertificates.verify(cert,networkId,t.issuerSpki)==walletId)
            require(Ecdsa.verify(cert[2].bytesValue().copy(),ProtocolIds.bindingMessage(bindingBody),binding[1].bytesValue().copy()))
        }
    }
    fun prepareOnline(kind:OnlineKind,bodyBytes:ByteArray,targetAlias:String?=null,targetBundle:ByteArray?=null):OnlineIntent=db.write { d ->
        val t=trust();policy(t)
        val body=ProtocolSchema.decode(if(kind==OnlineKind.REDEEM)Type.REDEEM_BODY else Type.REFRESH_BODY,
            bodyBytes,structuralLimits,storageLimits)
        val id=if(kind==OnlineKind.REDEEM)ProtocolIds.redeemId(body) else ProtocolIds.refreshId(body,structuralLimits)
        val coinId=body[2].bytesValue()
        val coin=available(d,t).single { it.coin.coinId==coinId }
        val intent=OnlineIntent(id,coinId,kind,Bytes.of(bodyBytes),targetAlias,targetBundle?.let(Bytes::of),null,"PREPARED")
        verifyOnline(d,intent,t,coin)
        if(targetAlias!=null) {
            require(d.one("SELECT 1 FROM coins WHERE alias=?",targetAlias){true}!=true)
            require(d.one("SELECT 1 FROM offers WHERE alias=?",targetAlias){true}!=true)
            require(d.one("SELECT 1 FROM transfers WHERE change_alias=?",targetAlias){true}!=true)
        }
        d.insertRow("settlement_queue","id" to id.hex(),"coin_id" to coinId.hex(),"kind" to kind.name,
            "body" to bodyBytes,"target_alias" to targetAlias,"target_bundle" to targetBundle,"state" to "PREPARED")
        check(d.update("coins",values("state" to "PREPARED","tx_id" to id.hex()),"id=? AND state='AVAILABLE'",arrayOf(coinId.hex()))==1)
        intent
    }
    fun cancelOnlineUnsigned(id:Bytes):Boolean=db.write { d ->
        val intent=online(d,id)
        if(intent.state!="PREPARED")return@write false
        check(d.update("coins",values("state" to "AVAILABLE","tx_id" to null),"id=? AND tx_id=? AND state=\'PREPARED\'",arrayOf(intent.coinId.hex(),id.hex()))==1)
        d.setState("settlement_queue","CANCELLED","id=?",id.hex())
        true
    }
    fun beginOnlineSigning(id:Bytes):SigningTicket=db.write { d ->
        val t=trust();val intent=online(d,id)
        require(intent.state=="PREPARED")
        val coin=coins(d).single { it.coin.coinId==intent.coinId }
        verifyOnline(d,intent,t,coin);requireLocalKey(coin.alias,coin.coin.output.ownerSpki)
        require(d.one("SELECT 1 FROM spends WHERE coin_id=?",intent.coinId.hex()){true}!=true)
        check(d.setState("coins","SIGNING","id=? AND tx_id=? AND state='PREPARED'",intent.coinId.hex(),id.hex())==1)
        check(d.setState("settlement_queue","SIGNING","id=? AND state='PREPARED'",id.hex())==1)
        SigningTicket(id,intent.coinId,coin.alias)
    }
    fun saveOnlineSignature(ticket:SigningTicket,signature:ByteArray)=db.write { d ->
        val intent=online(d,ticket.txId)
        require(intent.coinId==ticket.coinId)
        val coin=coins(d).single{it.coin.coinId==ticket.coinId}
        require(coin.alias==ticket.alias && Ecdsa.verify(coin.coin.output.ownerSpki.copy(),intent.message(),signature))
        check(d.update("settlement_queue",values("signature" to signature,"state" to "SIGNED_PENDING"),
            "id=? AND state IN ('SIGNING','UNCERTAIN')",arrayOf(intent.id.hex()))==1)
        check(d.setState("coins","SIGNED_PENDING","id=? AND tx_id=? AND state IN ('SIGNING','UNCERTAIN')",ticket.coinId.hex(),ticket.txId.hex())==1)
    }
    fun failOnlineSigning(ticket:SigningTicket,lost:Boolean)=db.write { d ->
        val next=if(lost)"LOST" else "UNCERTAIN"
        check(d.setState("settlement_queue",next,"id=? AND coin_id=? AND state='SIGNING'",ticket.txId.hex(),ticket.coinId.hex())==1)
        check(d.setState("coins",next,"id=? AND tx_id=? AND state='SIGNING'",ticket.coinId.hex(),ticket.txId.hex())==1)
    }
    /** Only an authenticated issuer result, bound to this exact report/request, may call this.
     * Stored request bytes are retained for audit/idempotency. BLOCKED never restores balance.
     */
    internal fun applyOnlineResult(id:Bytes,kind:OnlineKind,coinId:Bytes,blocked:Boolean,
                                   mintBundle:ByteArray?,authenticatedResult:ByteArray)=db.write { d ->
        val intent=online(d,id)
        require(intent.kind==kind && intent.coinId==coinId && intent.signature!=null)
        if(intent.state in setOf("SETTLED","BLOCKED")) {
            val old=d.one("SELECT result FROM settlement_queue WHERE id=?",id.hex()){it.getBlob(0)}
            // The entry is immutable even if a later signed envelope contains newer trust.
            require((intent.state=="BLOCKED")==blocked && old!=null)
            fun entry(raw:ByteArray)=decode(raw)[0].dict()[4].array().map{it.dict()}.single{it[0].bytesValue()==id}
            require(entry(old)==entry(authenticatedResult)) { "Conflicting issuer result" }
            return@write
        }
        require(intent.state=="SIGNED_PENDING")
        if(blocked) {
            require(mintBundle==null)
            d.setState("coins","LOST","id=? AND tx_id=? AND state='SIGNED_PENDING'",coinId.hex(),id.hex())
            d.update("settlement_queue",values("state" to "BLOCKED","result" to authenticatedResult),"id=?",arrayOf(id.hex()))
            return@write
        }
        val t=trust();val p=policy(t)
        if(kind==OnlineKind.REFRESH) {
            val bundle=requireNotNull(mintBundle)
            val graph=verifier.validateHistory(bundle,t)
            val raw=ProtocolSchema.decode(Type.PROOF_BUNDLE,bundle,structuralLimits,storageLimits)
            require(raw[1].dict().values.isEmpty() && raw[0].dict().values.size==1)
            val mint=Mint.fromCbor(raw[0].dict().values.values.single(),structuralLimits)
            require(mint.body.kind==MintKind.REFRESH && mint.body.refreshedCoinId==coinId)
            val out=graph.coins.values.single()
            val oldCoin=coins(d).single{it.coin.coinId==coinId}
            val body=decode(intent.body.copy())
            require(out.output.amount==oldCoin.coin.output.amount && out.output.ownerWalletId==walletId &&
                out.output.ownerSpki==body[3].bytesValue() && out.output.attestationHash==ProtocolIds.proofId(body[4],structuralLimits))
            require(!quarantined(d,coinId,t) && (graph.coins.keys+graph.inputIds).none { it in t.quarantinedCoins || locallyQuarantined(d,it) })
            require(walletId !in t.revokedWallets)
            // Pending refresh value was reserved by held(); replace it atomically, don't add twice.
            require(ProtocolSchema.checkedSum(listOf(held(d),reserved(d,null)))<=p.holdMax)
            val ancestry=mutableSetOf<Bytes>()
            d.rows("SELECT ancestor FROM dependencies WHERE coin_id=?",coinId.hex()){ancestry.add(it.getString(0).idBytes())}
            insertCoin(d,out,requireNotNull(intent.targetAlias),bundle,ancestry+graph.coins.keys+graph.inputIds)
        } else require(mintBundle==null)
        check(d.setState("coins","SETTLED","id=? AND tx_id=? AND state='SIGNED_PENDING'",coinId.hex(),id.hex())==1)
        d.update("settlement_queue",values("state" to "SETTLED","result" to authenticatedResult),"id=?",arrayOf(id.hex()))
    }
    override fun close()=db.close()
}
