package pl.cherryjuice.otc.protocol

/** Structural checks only. Authentication, graph consistency and policy history belong to ProofVerifier. */
object ProtocolSchema {
    enum class Type {
        KEY_PROOF, OUTPUT, MINT_BODY, MINT, WALLET_CERT, OFFER_BODY, OFFER,
        KEY_BINDING_BODY, KEY_BINDING, TX_BODY, TRANSACTION, WITNESS, COIN, PROOF_BUNDLE,
        POLICY, SIGNED_POLICY, MODEL_RULE, REVOKED_MODEL, TRUST_BODY, TRUST_PACKAGE,
        REDEEM_BODY, REFRESH_BODY, SESSION_CONTEXT, READY_BODY, READY_RECEIPT,
        RESUME_BODY, RESUME, REDEEM, REFRESH, SETTLEMENT_BODY, SETTLEMENT_REPORT
    }
    data class Limits(val maxInputs: Int = 8, val maxNodes: Int = 128, val maxCertsPerProof: Int = 8) {
        init { require(maxInputs in 1..1024 && maxNodes in 1..4096 && maxCertsPerProof in 1..32) }
    }
    fun decode(type: Type, encoded: ByteArray, limits: Limits = Limits(),
               cborLimits: CborLimits = CborLimits()): Cbor.Dict =
        validate(type, CborCodec.decode(encoded, cborLimits), limits)

    fun encode(type: Type, value: Cbor, limits: Limits = Limits(),
               cborLimits: CborLimits = CborLimits()): ByteArray =
        CborCodec.encode(validate(type, value, limits), cborLimits)

    fun decodeTrust(encoded: ByteArray, limits: Limits = Limits(),
                    maxTrustBytes: Int = 64 * 1024): Cbor.Dict =
        decode(Type.TRUST_PACKAGE,encoded,limits,CborLimits(maxBytes=maxTrustBytes))

    private fun fields(v: Cbor, size: Int): List<Cbor> {
        val map = (v as? Cbor.Dict)?.values ?: error("Expected record")
        require(map.keys == (0 until size).map(::uint).toSet()) { "Unknown or missing fields" }
        return List(size) { map.getValue(uint(it)) }
    }
    private fun unsigned(v: Cbor, positive: Boolean = false): ULong {
        val n = (v as? Cbor.UInt)?.value ?: error("Expected uint")
        require(!positive || n > 0uL)
        return n
    }
    private fun number(v: Cbor, allowed: Set<ULong>) { require(unsigned(v) in allowed) }
    private fun b(v: Cbor, min: Int, max: Int = min): Bytes {
        val data = (v as? Cbor.Bstr)?.value ?: error("Expected bytes")
        require(data.size in min..max)
        return data
    }
    private fun id(v: Cbor) = b(v,32)
    private fun spki(v: Cbor) = b(v,1,512)
    private fun signature(v: Cbor) = b(v,8,72)
    private fun text(v: Cbor, max: Int = 256): String {
        val s = (v as? Cbor.Text)?.value ?: error("Expected text")
        require(s.isNotEmpty() && s.toByteArray(Charsets.UTF_8).size <= max)
        return s
    }
    private fun array(v: Cbor, min: Int = 0, max: Int = 4096): List<Cbor> {
        val a = (v as? Cbor.Arr)?.values ?: error("Expected array")
        require(a.size in min..max)
        return a
    }

    fun validate(type: Type, value: Cbor, l: Limits = Limits()): Cbor.Dict {
        fun rec(t: Type, v: Cbor) = validate(t,v,l)
        fun arr(t: Type, v: Cbor, min: Int = 0, max: Int = 4096) { array(v,min,max).forEach { rec(t,it) } }
        fun dict(t: Type?, v: Cbor): Int {
            val m = (v as? Cbor.Dict)?.values ?: error("Expected proof dictionary")
            require(m.size <= 4096)
            m.forEach { (k,x) -> id(k); if(t == null) b(x,1,32768) else rec(t,x) }
            return m.size
        }
        fun version(f: List<Cbor>) { number(f[0],setOf(1uL)); id(f[1]) }
        fun signed(body: Type) { val f=fields(value,2); rec(body,f[0]); signature(f[1]) }
        when(type) {
            Type.KEY_PROOF -> { val f=fields(value,3); spki(f[0]); val hashes=array(f[1],1,l.maxCertsPerProof).map(::id); require(hashes.distinct().size==hashes.size); id(f[2]) }
            Type.OUTPUT -> { val f=fields(value,4); unsigned(f[0],true); spki(f[1]); id(f[2]); id(f[3]) }
            Type.MINT_BODY -> {
                val f=fields(value,9); version(f); require(text(f[2])=="OTC-TEST"); id(f[3]); id(f[4])
                number(f[5],setOf(1uL,2uL)); val old=id(f[6]); require((unsigned(f[5])==1uL)==(old==Bytes.of(ByteArray(32))))
                id(f[7]); arr(Type.OUTPUT,f[8],1,if(unsigned(f[5])==2uL) 1 else 4096)
                checkedSum(array(f[8]).map { unsigned(fields(it,4)[0],true) })
            }
            Type.MINT -> signed(Type.MINT_BODY)
            Type.WALLET_CERT -> { val f=fields(value,6); version(f); spki(f[2]); number(f[3],setOf(1uL,2uL)); text(f[4]); signature(f[5]) }
            Type.OFFER_BODY -> { val f=fields(value,8); version(f); id(f[2]); unsigned(f[3],true); id(f[4]); spki(f[5]); id(f[6]); id(f[7]) }
            Type.OFFER -> { val f=fields(value,3); rec(Type.OFFER_BODY,f[0]); rec(Type.WALLET_CERT,f[1]); signature(f[2]) }
            Type.KEY_BINDING_BODY -> { val f=fields(value,6); version(f); spki(f[2]); (3..5).forEach { id(f[it]) } }
            Type.KEY_BINDING -> signed(Type.KEY_BINDING_BODY)
            Type.TX_BODY -> {
                val f=fields(value,8); version(f); require(text(f[2])=="OTC-TEST"); (3..5).forEach { id(f[it]) }
                val inputs=array(f[6],1,l.maxInputs).map(::id)
                require(inputs.zipWithNext().all { (a,b) -> a<b }) { "Unsorted or duplicate inputs" }
                arr(Type.OUTPUT,f[7],1,2)
                checkedSum(array(f[7],1,2).map { unsigned(fields(it,4)[0],true) })
            }
            Type.WITNESS -> { val f=fields(value,2); id(f[0]); signature(f[1]) }
            Type.TRANSACTION -> {
                val f=fields(value,2); rec(Type.TX_BODY,f[0]); arr(Type.WITNESS,f[1],1,l.maxInputs)
                val inputs=array(fields(f[0],8)[6]).map(::id).toSet()
                val witnesses=array(f[1]).map { id(fields(it,2)[0]) }
                require(witnesses.size==inputs.size && witnesses.toSet()==inputs)
            }
            Type.COIN -> { val f=fields(value,4); id(f[0]); id(f[1]); unsigned(f[2]); rec(Type.OUTPUT,f[3]) }
            Type.PROOF_BUNDLE -> {
                val f=fields(value,8)
                require(dict(Type.MINT,f[0])+dict(Type.TRANSACTION,f[1])<=l.maxNodes)
                dict(Type.OFFER,f[2]); dict(Type.KEY_PROOF,f[3]); dict(null,f[4]); dict(Type.KEY_BINDING,f[5]); dict(Type.WALLET_CERT,f[6]); dict(Type.SIGNED_POLICY,f[7])
            }
            Type.POLICY -> { val f=fields(value,10); (0..8).forEach { unsigned(f[it],true) }; unsigned(f[9]) }
            Type.SIGNED_POLICY -> signed(Type.POLICY)
            Type.MODEL_RULE -> { val f=fields(value,if((value as? Cbor.Dict)?.values?.size==6)6 else 4); text(f[0]); text(f[1]); val profiles=array(f[2],1,2).map { unsigned(it) }; require(profiles.all { it in setOf(1uL,2uL) } && profiles.distinct().size==profiles.size); number(f[3],setOf(0uL,1uL)); if(f.size==6){require(profiles.size==1);number(f[4],setOf(1uL,2uL));number(f[5],setOf(0uL,1uL))} }
            Type.REVOKED_MODEL -> { val f=fields(value,if((value as? Cbor.Dict)?.values?.size==4)4 else 3); text(f[0]); text(f[1]); number(f[2],setOf(1uL,2uL));if(f.size==4)number(f[3],setOf(1uL,2uL)) }
            Type.TRUST_BODY -> {
                val f=fields(value,11); unsigned(f[0],true); id(f[1]); unsigned(f[2],true)
                array(f[3],1).forEach(::spki); array(f[4],1).forEach { b(it,1,32768) }
                rec(Type.SIGNED_POLICY,f[5]); arr(Type.MODEL_RULE,f[6]); array(f[7]).forEach { b(it,1,32) }
                arr(Type.REVOKED_MODEL,f[8]); array(f[9]).forEach(::id); array(f[10]).forEach(::id)
            }
            Type.TRUST_PACKAGE -> signed(Type.TRUST_BODY)
            Type.REDEEM_BODY -> { val f=fields(value,5); version(f); (2..4).forEach { id(f[it]) } }
            Type.REFRESH_BODY -> { val f=fields(value,7); version(f); id(f[2]); spki(f[3]); rec(Type.KEY_PROOF,f[4]); rec(Type.KEY_BINDING,f[5]); id(f[6]) }
            Type.SESSION_CONTEXT -> { val f=fields(value,5); id(f[0]); id(f[1]); (2..4).forEach { text(f[it]) } }
            Type.READY_BODY -> { val f=fields(value,8); version(f); rec(Type.SESSION_CONTEXT,f[2]); (3..7).forEach { id(f[it]) } }
            Type.READY_RECEIPT -> signed(Type.READY_BODY)
            Type.RESUME_BODY -> { val f=fields(value,8); version(f); (2..7).forEach { id(f[it]) } }
            Type.RESUME -> signed(Type.RESUME_BODY)
            Type.REDEEM -> signed(Type.REDEEM_BODY)
            Type.REFRESH -> signed(Type.REFRESH_BODY)
            Type.SETTLEMENT_BODY -> { val f=fields(value,7); version(f); rec(Type.WALLET_CERT,f[2]); rec(Type.PROOF_BUNDLE,f[3]); arr(Type.REDEEM,f[4]); arr(Type.REFRESH,f[5]); unsigned(f[6]) }
            Type.SETTLEMENT_REPORT -> signed(Type.SETTLEMENT_BODY)
        }
        return value as Cbor.Dict
    }

    fun checkedSum(values: Iterable<ULong>): ULong {
        var sum=0uL
        values.forEach { require(it <= ULong.MAX_VALUE-sum) { "Amount overflow" }; sum+=it }
        return sum
    }
}
