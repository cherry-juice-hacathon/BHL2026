package pl.cherryjuice.otc.proof

import pl.cherryjuice.otc.attestation.*
import pl.cherryjuice.otc.crypto.Ecdsa
import pl.cherryjuice.otc.protocol.*
import pl.cherryjuice.otc.protocol.ProtocolSchema.Type

/**
 * Verifies a complete, bounded ancestor bundle and optional paid transaction.
 * No storage, network calls, signing or balance changes. Caller must run FINAL again
 * with the newest trust snapshot under the same DB write lock used to credit funds.
 */
class ProofVerifier(private val walletCertificateMessage: WalletCertificateMessage) {
    private val structural = ProtocolSchema.Limits(1024,4096,32)

    private fun signature(key: Bytes, message: ByteArray, sig: Bytes) {
        require(Ecdsa.verify(key.copy(),message,sig.copy())) { "Invalid signature" }
    }
    private fun signedPolicy(value: Cbor.Dict, issuer: Bytes): ProofPolicy {
        ProtocolSchema.validate(Type.SIGNED_POLICY,value,structural)
        val policy=ProofPolicy.from(value[0].dict())
        signature(issuer,ProtocolIds.policyMessage(policy.hash),value[1].bytesValue())
        return policy
    }

    /** Verify an ancestor bundle. All supplied nodes must validate; no unverified cache. */
    fun validateHistory(bundleBytes: ByteArray, trust: ProofTrust): VerifiedGraph =
        verify(bundleBytes,trust,null,null,null,null)

    /** Local history for online refresh: independently bounded, not the current P2P size cap. */
    fun validateStoredHistory(bundleBytes:ByteArray,trust:ProofTrust):VerifiedGraph =
        verify(bundleBytes,trust,null,null,null,null,true)

    /** PREPARE: paidBody is canonical TxBody, no paid witnesses. */
    fun prepare(bundleBytes: ByteArray, paidBody: ByteArray, expected: ExpectedPayment,
                trust: ProofTrust): VerifiedGraph =
        verify(bundleBytes,trust,paidBody,expected,GraphMode.PREPARE,null)

    /** Existing immutable, receiver-authorized intent; no paid witnesses yet. */
    fun verifyPreparedIntent(bundleBytes:ByteArray,paidBody:ByteArray,readyReceipt:ByteArray,
                             expected:ExpectedPayment,trust:ProofTrust):VerifiedGraph =
        verify(bundleBytes,trust,paidBody,expected,GraphMode.PREPARE,readyReceipt)

    /** FINAL: canonical Transaction and signed local READY receipt required, even on resume. */
    fun finalizePayment(bundleBytes: ByteArray, paidTransaction: ByteArray, readyReceipt: ByteArray,
                        expected: ExpectedPayment, trust: ProofTrust): VerifiedGraph =
        verify(bundleBytes,trust,paidTransaction,expected,GraphMode.FINAL,readyReceipt)

    private data class Node(val id: Bytes, val mint: Mint?, val tx: TxBody?,
                            val witnesses: List<Witness>, val rawBody: Cbor.Dict, val paid: Boolean) {
        val outputs get() = mint?.body?.outputs ?: requireNotNull(tx).outputs
        val inputs get() = tx?.inputs.orEmpty()
        val policyHash get() = mint?.body?.policyHash ?: requireNotNull(tx).policyHash
    }

    private fun verify(bundleBytes: ByteArray, trust: ProofTrust, paidBytes: ByteArray?,
                       expected: ExpectedPayment?, mode: GraphMode?, receiptBytes: ByteArray?, stored:Boolean=false): VerifiedGraph {
        val current=signedPolicy(trust.currentSignedPolicy,trust.issuerSpki)
        require(!stored || mode==null)
        val maxBytes=if(stored) 1024*1024 else current.maxBundleBytes
        val limits=CborLimits(maxBytes=maxBytes)
        val wireSize=bundleBytes.size.toLong()+(paidBytes?.size?:0)+(receiptBytes?.size?:0)
        require(wireSize<=maxBytes)
        val bundle=ProtocolSchema.decode(Type.PROOF_BUNDLE,bundleBytes,structural,limits)
        fun table(i: Int)=bundle[i].dict().values.mapKeys { (k,_) -> k.bytesValue() }
        val mints=table(0); val transactions=table(1); val offers=table(2)
        val proofs=table(3); val certs=table(4); val bindings=table(5)
        val wallets=table(6); val policies=table(7)

        val policyCache=mutableMapOf<Bytes,ProofPolicy>()
        fun policy(id: Bytes): ProofPolicy=policyCache.getOrPut(id) {
            val p=signedPolicy(policies.getValue(id).dict(),trust.issuerSpki)
            require(p.hash==id); p
        }
        // Check dictionary IDs even for auxiliary entries not needed by the paid path.
        policies.keys.forEach { policy(it) }
        proofs.forEach { (id,v) -> require(ProtocolIds.proofId(v,structural)==id) }
        certs.forEach { (id,v) -> require(ProtocolIds.certHash(v.bytesValue())==id) }
        offers.forEach { (id,v) -> require(ProtocolIds.offerId(v.dict()[0])==id) }
        bindings.forEach { (id,v) -> require(v.dict()[0].dict()[3].bytesValue()==id) }

        val walletCache=mutableMapOf<Bytes,Bytes>()
        fun verifyWalletCert(cert: Cbor.Dict): Bytes {
            ProtocolSchema.validate(Type.WALLET_CERT,cert)
            require(cert[1].bytesValue()==trust.networkId)
            val key=cert[2].bytesValue()
            Ecdsa.publicKey(key.copy())
            val body=record(*(0..4).map { cert[it] }.toTypedArray())
            signature(trust.issuerSpki,walletCertificateMessage.encode(body),cert[5].bytesValue())
            return ProtocolIds.walletId(key)
        }
        fun wallet(id: Bytes): Bytes=walletCache.getOrPut(id) {
            val cert=wallets.getValue(id).dict()
            require(verifyWalletCert(cert)==id)
            cert[2].bytesValue()
        }
        wallets.keys.forEach { wallet(it) }

        val nodes=linkedMapOf<Bytes,Node>()
        val serials=mutableSetOf<Bytes>()
        val refreshed=mutableSetOf<Bytes>()
        mints.forEach { (id,value) ->
            val mint=Mint.fromCbor(value,structural)
            val body=value.dict()[0].dict()
            require(ProtocolIds.mintId(body,structural)==id && mint.body.networkId==trust.networkId)
            require(mint.body.issuerId==ProtocolIds.keyId(trust.issuerSpki))
            require(serials.add(mint.body.serial)) { "Duplicate mint serial" }
            if(mint.body.kind==MintKind.REFRESH) require(refreshed.add(mint.body.refreshedCoinId))
            signature(trust.issuerSpki,ProtocolIds.mintMessage(id),mint.signature)
            require(nodes.put(id,Node(id,mint,null,emptyList(),body,false))==null)
        }
        transactions.forEach { (id,value) ->
            val tx=Transaction.fromCbor(value,structural)
            require(ProtocolIds.txId(tx.body,structural)==id && tx.body.networkId==trust.networkId)
            require(nodes.put(id,Node(id,null,tx.body,tx.witnesses,value.dict()[0].dict(),false))==null)
        }
        val paid=if(mode!=null) {
            requireNotNull(expected)
            requireNotNull(paidBytes)
            val signed=if(mode==GraphMode.FINAL) Transaction.fromCbor(
                ProtocolSchema.decode(Type.TRANSACTION,paidBytes,structural,limits),structural) else null
            val body=signed?.body ?: TxBody.fromCbor(ProtocolSchema.decode(Type.TX_BODY,paidBytes,structural,limits),structural)
            require(body.networkId==trust.networkId)
            val id=ProtocolIds.txId(body,structural)
            val node=Node(id,null,body,signed?.witnesses.orEmpty(),body.toCbor(structural),true)
            require(nodes.put(id,node)==null) { "Paid transaction must be separate from ancestors" }
            node
        } else null
        require(nodes.isNotEmpty() && nodes.size<=if(stored) 4096 else current.maxNodes)
        if(mode==GraphMode.PREPARE && receiptBytes==null) require(paid!!.policyHash==current.hash)

        // Index deterministic output IDs before processing. Reject duplicate coin IDs and
        // repeated coin keys even across unrelated branches of the submitted graph.
        val coins=linkedMapOf<Bytes,Coin>()
        val owners=mutableSetOf<Bytes>()
        nodes.values.forEach { node ->
            node.outputs.forEachIndexed { index,out ->
                val coin=Coin(node.id,index.toULong(),out)
                require(coins.put(coin.coinId,coin)==null)
                require(owners.add(ProtocolIds.keyId(out.ownerSpki))) { "Reused coin key" }
            }
        }
        if(paid!=null) {
            val required=mutableSetOf<Bytes>()
            val queue=java.util.ArrayDeque<Bytes>()
            queue.add(paid.id)
            while(queue.isNotEmpty()) {
                val id=queue.removeFirst()
                if(required.add(id)) nodes.getValue(id).inputs.forEach { queue.add(coins.getValue(it).originId) }
            }
            require(required==nodes.keys) { "Unrelated ancestor node" }
        }

        val attestation=AttestationVerifier(trust.attestationPolicy)
        var experimental=false
        fun verifyOutput(out: Output, pol: ProofPolicy, age: ProofAge, challenge: Bytes?) {
            val proof=KeyProof.fromCbor(proofs.getValue(out.attestationHash),structural)
            require(proof.spki==out.ownerSpki && proof.chain.size<=pol.maxCertsPerProof)
            if(challenge!=null) require(proof.challenge==challenge)
            val chain=proof.chain.map { certs.getValue(it).bytesValue().copy() }
            val result=attestation.verify(KeyAttestation(proof.spki.copy(),chain,proof.challenge.copy()),
                (challenge?:proof.challenge).copy(),age)
            experimental=experimental||result.experimental
            val binding=bindings.getValue(out.attestationHash).dict()
            val b=binding[0].dict()
            require(b[1].bytesValue()==trust.networkId && b[2].bytesValue()==out.ownerSpki &&
                b[3].bytesValue()==out.attestationHash && b[4].bytesValue()==out.ownerWalletId &&
                b[5].bytesValue()==proof.challenge)
            signature(wallet(out.ownerWalletId),ProtocolIds.bindingMessage(b),binding[1].bytesValue())
        }

        val processed=mutableSetOf<Bytes>()
        val spendBy=mutableMapOf<Bytes,SignedSpend>()
        val pendingClaims=mutableSetOf<Bytes>()
        val conflicts=mutableListOf<SpendConflict>()
        val signedSpends=mutableListOf<SignedSpend>()
        val allInputs=mutableSetOf<Bytes>()
        var payer: Bytes?=null
        var receiver: Bytes?=null
        val usedOffers=mutableSetOf<Bytes>()
        // Kahn-style bounded traversal, no recursion on untrusted graph.
        while(processed.size<nodes.size) {
            val ready=nodes.values.filter { n -> n.id !in processed &&
                n.inputs.all { input -> coins[input]?.originId?.let { it in processed } == true } }
            require(ready.isNotEmpty()) { "Missing input or cyclic graph" }
            ready.forEach { n ->
                val pol=policy(n.policyHash)
                if(n.mint!=null) {
                    if(n.mint.body.kind==MintKind.ISSUE)
                        require(n.outputs.all { it.amount<=pol.maxOutput })
                    n.outputs.forEach { verifyOutput(it,pol,ProofAge.HISTORICAL,null) }
                } else {
                    val tx=requireNotNull(n.tx)
                    require(tx.inputs.size<=pol.maxInputs)
                    val ins=tx.inputs.map { coins.getValue(it).output }
                    val owner=ins.first().ownerWalletId
                    require(ins.all { it.ownerWalletId==owner }) { "Mixed payer wallets" }
                    require(ProtocolSchema.checkedSum(ins.map { it.amount })==
                        ProtocolSchema.checkedSum(tx.outputs.map { it.amount })) { "Value not conserved" }
                    require(tx.outputs.all { it.amount<=maxOf(pol.maxOutput,ins.maxOf { input -> input.amount }) })
                    val offer=offers.getValue(tx.offerId).dict()
                    val ob=offer[0].dict()
                    val cert=offer[1].dict()
                    val receiving=ob[7].bytesValue()
                    require(ob[1].bytesValue()==trust.networkId && verifyWalletCert(cert)==receiving)
                    require(wallet(receiving)==cert[2].bytesValue())
                    signature(cert[2].bytesValue(),ProtocolIds.offerMessage(tx.offerId),offer[2].bytesValue())
                    require(usedOffers.add(tx.offerId)) { "Offer reused" }
                    val out=tx.outputs.first()
                    require(out.amount==ob[3].uintValue() && out.ownerSpki==ob[5].bytesValue() &&
                        out.attestationHash==ob[6].bytesValue() && out.ownerWalletId==receiving)
                    if(tx.outputs.size==2) require(tx.outputs[1].ownerWalletId==owner) { "Change to wrong wallet" }
                    if(n.paid) {
                        val e=requireNotNull(expected)
                        require(owner==e.peerWalletId && receiving==e.receiverWalletId)
                        require(ob==e.localOfferBody)
                        val context=ProtocolSchema.validate(Type.SESSION_CONTEXT,e.originalSession)
                        val sid=ProtocolIds.sessionId(context[0].bytesValue(),context[1].bytesValue(),
                            context[2].textValue(),context[3].textValue(),context[4].textValue())
                        require(ob[2].bytesValue()==sid)
                        if(tx.outputs.size==2) require(e.changeChallenge!=null)
                        if(mode==GraphMode.FINAL || receiptBytes!=null) {
                            val receipt=ProtocolSchema.decode(Type.READY_RECEIPT,requireNotNull(receiptBytes),structural,limits)
                            val rb=receipt[0].dict()
                            require(rb[1].bytesValue()==trust.networkId && rb[2]==context &&
                                rb[3].bytesValue()==n.id && rb[4].bytesValue()==ProtocolIds.coinId(n.id,0uL) &&
                                rb[5].bytesValue()==tx.offerId && rb[6].bytesValue()==owner && rb[7].bytesValue()==receiving)
                            signature(wallet(receiving),ProtocolIds.readyMessage(rb),receipt[1].bytesValue())
                        }
                        payer=owner; receiver=receiving
                    }
                    val age=when {
                        !n.paid -> ProofAge.HISTORICAL
                        mode==GraphMode.PREPARE && receiptBytes==null -> ProofAge.NEW_KEY
                        else -> ProofAge.READY_VALIDATED
                    }
                    tx.outputs.forEachIndexed { index,o ->
                        val challenge=if(n.paid) {
                            if(index==0) expected!!.receiverChallenge else requireNotNull(expected!!.changeChallenge)
                        } else null
                        verifyOutput(o,pol,age,challenge)
                    }
                    val witnesses=n.witnesses.associateBy { it.coinId }
                    tx.inputs.forEach { input ->
                        allInputs.add(input)
                        if(n.paid && mode==GraphMode.PREPARE) {
                            require(input !in spendBy && pendingClaims.add(input)) { "Input already spent" }
                        } else {
                            val w=witnesses.getValue(input)
                            signature(coins.getValue(input).output.ownerSpki,ProtocolIds.spendMessage(n.id,input),w.signature)
                            val spend=SignedSpend(input,n.id,n.rawBody,w.signature)
                            val previous=spendBy.putIfAbsent(input,spend)
                            if(previous!=null && previous.txId!=spend.txId) conflicts.add(SpendConflict(previous,spend))
                            signedSpends.add(spend)
                        }
                    }
                }
                processed.add(n.id)
            }
        }
        require(refreshed.none { it in allInputs }) { "Refreshed input also spent in graph" }
        if(conflicts.isNotEmpty()) throw GraphConflict(conflicts.toList())
        val receiverCoin=paid?.let { coins.getValue(ProtocolIds.coinId(it.id,0uL)) }
        return VerifiedGraph(paid?.id,payer,receiver,receiverCoin,paid?.policyHash,mode,trust.version,
            coins.toMap(),signedSpends.toList(),(allInputs+refreshed).toSet(),nodes.size,wireSize.toInt(),experimental)
    }

    /**
     * Pure state check; must be called under the wallet write lock after revalidation
     * against latest trust. FINAL graph includes verified signatures; PREPARE is never a credit.
     * Full encoded envelope size comes from transport/receipt assembly, not peer claims.
     */
    fun checkCurrentAcceptance(graph: VerifiedGraph, trust: ProofTrust, state: LocalAcceptanceState,
                               fullEnvelopeBytes: Int): AcceptanceResult {
        val txId=graph.txId ?: return AcceptanceResult.Rejected("Not a payment")
        val coin=graph.receiverCoin ?: return AcceptanceResult.Rejected("Missing receiver")
        if(graph.trustVersion!=trust.version) return AcceptanceResult.Rejected("Revalidate current trust")
        val policy=signedPolicy(trust.currentSignedPolicy,trust.issuerSpki)
        val conflicts=graph.signedSpends.mapNotNull { spend ->
            state.verifiedSpends[spend.coinId]?.takeIf { it.txId!=spend.txId }?.let { SpendConflict(it,spend) }
        }
        if(conflicts.isNotEmpty()) return AcceptanceResult.Conflict(conflicts)
        if(graph.mode==GraphMode.PREPARE && graph.inputIds.any { input ->
                input in state.verifiedSpends && graph.signedSpends.none { it.coinId==input &&
                    it.txId==state.verifiedSpends[input]?.txId }
            }) return AcceptanceResult.Rejected("Known spend")
        if(graph.payer in trust.revokedWallets || graph.receiver in trust.revokedWallets)
            return AcceptanceResult.Rejected("Revoked wallet")
        if((graph.coins.keys+graph.inputIds).any { it in trust.quarantinedCoins })
            return AcceptanceResult.Rejected("Quarantined ancestry")
        if(graph.mode==GraphMode.PREPARE && graph.policyHash!=policy.hash)
            return AcceptanceResult.Rejected("Changed policy")
        if(graph.nodeCount>policy.maxNodes || fullEnvelopeBytes<graph.bundleBytes || fullEnvelopeBytes>policy.maxBundleBytes)
            return AcceptanceResult.Rejected("Package limit")
        if(coin.coinId in state.creditedOrSpent || !state.localKeyExists ||
            (state.offerBoundTx!=null && state.offerBoundTx!=txId))
            return AcceptanceResult.Rejected("Offer/key/credit state")
        val total=try { ProtocolSchema.checkedSum(listOf(state.heldBalance,state.otherReservations,coin.output.amount)) }
            catch(_:IllegalArgumentException) { return AcceptanceResult.Rejected("Balance overflow") }
        if(total>policy.holdMax) return AcceptanceResult.Rejected("Hold limit")
        return AcceptanceResult.Allowed
    }
}
