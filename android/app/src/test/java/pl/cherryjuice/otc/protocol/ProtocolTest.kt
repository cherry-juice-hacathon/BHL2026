package pl.cherryjuice.otc.protocol

import org.junit.Assert.*
import org.junit.Test
import pl.cherryjuice.otc.crypto.SpendMessage
import pl.cherryjuice.otc.protocol.ProtocolSchema.Type

class ProtocolTest {
    private fun hex(s: String) = s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    private fun ByteArray.hex() = joinToString("") { "%02x".format(it.toInt() and 255) }
    private fun id(n: Int) = Bytes.of(ByteArray(32) { n.toByte() })
    private fun output(n: ULong) = Output(n,Bytes.of(byteArrayOf(1)),id(2),id(3))
    private fun tx(inputs: List<Bytes> = listOf(id(1),id(2)), outputs: List<Output> = listOf(output(30uL),output(70uL))) =
        TxBody(id(0),id(4),id(5),id(6),inputs,outputs)

    private fun rejects(block: () -> Unit) {
        try { block(); fail("Expected rejection") } catch (_: Exception) { /* expected */ }
    }

    @Test fun canonicalPrimitives() {
        val cases=mapOf("00" to 0uL,"17" to 23uL,"1818" to 24uL,"18ff" to 255uL,
            "190100" to 256uL,"1a00010000" to 65536uL,"1b0000000100000000" to 4294967296uL,
            "1bffffffffffffffff" to ULong.MAX_VALUE)
        for ((h,n) in cases) {
            assertEquals(Cbor.UInt(n),CborCodec.decode(hex(h)))
            assertEquals(h,CborCodec.encode(Cbor.UInt(n)).hex())
        }
        val value=Cbor.Dict(linkedMapOf(uint(1) to uint(2),uint(0) to uint(1)))
        assertEquals("a200010102",CborCodec.encode(value).hex())
    }

    @Test fun rejectsNonCanonicalOrUnsupportedCbor() {
        listOf("1800","190018","1a00000018","9f01ff","5f4101ff","bf0001ff","20","f4","f90000",
            "c000","61ff","a200010002","a201010002","0000","1bff","5affffffff","9affffffff",
            "a1616101","a1410001").forEach { h -> rejects { CborCodec.decode(hex(h)) } }
        rejects { CborCodec.decode(hex("81818100"),CborLimits(maxDepth=2)) }
        rejects { CborCodec.decode(hex("83000102"),CborLimits(maxItems=3)) }
        rejects { CborCodec.decode(hex("420001"),CborLimits(maxBytes=2)) }
    }

    @Test fun transactionRoundTripAndStructure() {
        val original=tx()
        val encoded=ProtocolSchema.encode(Type.TX_BODY,original.toCbor())
        val decoded=TxBody.fromCbor(ProtocolSchema.decode(Type.TX_BODY,encoded))
        assertEquals(original.inputs,decoded.inputs)
        assertEquals(original.outputs,decoded.outputs)
        assertArrayEquals(encoded,CborCodec.encode(decoded.toCbor()))
        assertEquals(ProtocolIds.txId(original),ProtocolIds.txId(decoded))
        rejects { tx(inputs=listOf(id(2),id(1))).toCbor() }
        rejects { tx(inputs=listOf(id(1),id(1))).toCbor() }
        rejects { tx(inputs=emptyList()).toCbor() }
        rejects { tx(outputs=listOf(output(0uL))).toCbor() }
        rejects { tx(outputs=listOf(output(ULong.MAX_VALUE),output(1uL))).toCbor() }
        rejects { tx().toCbor(ProtocolSchema.Limits(maxInputs=1)) }
        val unknown=Cbor.Dict(original.toCbor().values+ (uint(8) to uint(1)))
        rejects { ProtocolSchema.validate(Type.TX_BODY,unknown) }
        val version=Cbor.Dict(original.toCbor().values+ (uint(0) to uint(2)))
        rejects { ProtocolSchema.validate(Type.TX_BODY,version) }
    }

    @Test fun witnessesAndIds() {
        val body=tx()
        val sig=Bytes.of(ByteArray(8) { 1 })
        val valid=Transaction(body,listOf(Witness(id(1),sig),Witness(id(2),sig)))
        assertEquals(2,Transaction.fromCbor(valid.toCbor()).witnesses.size)
        rejects { Transaction(body,listOf(Witness(id(1),sig))).toCbor() }
        rejects { Transaction(body,listOf(Witness(id(1),sig),Witness(id(1),sig))).toCbor() }
        val origin=Bytes.of(ByteArray(32) { it.toByte() })
        assertEquals("b7ec1d46cb3b68279257b6f2586a59b33b974f8d9e7edf41d0b7c1997d4b6889",ProtocolIds.coinId(origin,0uL).copy().hex())
        assertNotEquals(ProtocolIds.coinId(origin,0uL),ProtocolIds.coinId(origin,1uL))
        assertArrayEquals(SpendMessage.encode(id(0).copy(),id(1).copy()),ProtocolIds.spendMessage(id(0),id(1)))
        val policy=CborCodec.decode(hex("aa000101194e2002080319c350041a000400000518800608071a00093a80081a00010000091a00015180"))
        assertEquals("285757453cdcd16db7c532564ad1d7c5aa74ebd925a04310252824cdd26e66a4",ProtocolIds.policyHash(policy).copy().hex())
    }

    @Test fun proofDictionaryAndMintRules() {
        val empty=Cbor.Dict(emptyMap())
        val bundle=record(empty,empty,empty,empty,empty,empty,empty,empty)
        assertEquals(bundle,ProtocolSchema.decode(Type.PROOF_BUNDLE,ProtocolSchema.encode(Type.PROOF_BUNDLE,bundle)))
        rejects { ProtocolSchema.validate(Type.PROOF_BUNDLE,record(empty,empty,empty,empty,empty,empty,empty)) }
        val mint=MintBody(id(1),id(2),id(3),MintKind.ISSUE,id(0),id(4),listOf(output(100uL)))
        assertEquals(mint.outputs,MintBody.fromCbor(mint.toCbor()).outputs)
        rejects { MintBody(id(1),id(2),id(3),MintKind.ISSUE,id(9),id(4),listOf(output(100uL))).toCbor() }
    }

    @Test fun byteKeysAreImmutableAndCompareByContent() {
        val source=ByteArray(32) { 2 }
        val key=Bytes.of(source)
        source[0]=1
        key.copy()[0]=3
        assertEquals(id(2),key)
        assertEquals("found",mapOf(key to "found")[id(2)])
    }
}
