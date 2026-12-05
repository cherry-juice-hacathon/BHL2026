package pl.cherryjuice.otc.crypto

import org.junit.Assert.*
import org.junit.Test
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import org.bouncycastle.asn1.*

class EcdsaTest {
    @Test fun spendMessageMatchesFixedCborVector() {
        val hex = SpendMessage.encode(ByteArray(32), ByteArray(32) { 1 })
            .joinToString("") { "%02x".format(it.toInt() and 255) }
        assertEquals("836c4f54432f5350454e442f76315820" + "00".repeat(32) + "5820" + "01".repeat(32), hex)
    }

    @Test fun validSignatureAndMutation() {
        val pair = KeyPairGenerator.getInstance("EC").apply {
            initialize(ECGenParameterSpec("secp256r1"))
        }.generateKeyPair()
        val message = SpendMessage.encode(ByteArray(32), ByteArray(32) { 1 })
        val raw = Signature.getInstance("SHA256withECDSA").run {
            initSign(pair.private); update(message); sign()
        }
        val sig = Ecdsa.normalize(raw)
        assertTrue(Ecdsa.verify(pair.public.encoded, message, sig))
        assertFalse(Ecdsa.verify(pair.public.encoded, message + byteArrayOf(0), sig))
        assertFalse(Ecdsa.verify(pair.public.encoded, message, sig + byteArrayOf(0)))
        val seq = ASN1Sequence.getInstance(ASN1Primitive.fromByteArray(sig))
        val s = ASN1Integer.getInstance(seq.getObjectAt(1)).value
        val order = java.math.BigInteger("FFFFFFFF00000000FFFFFFFFFFFFFFFFBCE6FAADA7179E84F3B9CAC2FC632551", 16)
        val high = DERSequence(arrayOf(seq.getObjectAt(0), ASN1Integer(order - s))).encoded
        assertFalse(Ecdsa.verify(pair.public.encoded, message, high))
        assertArrayEquals(sig, Ecdsa.normalize(high))
    }

    @Test fun wrongCurveIsRejected() {
        val pair = KeyPairGenerator.getInstance("EC").apply {
            initialize(ECGenParameterSpec("secp384r1"))
        }.generateKeyPair()
        assertFalse(Ecdsa.verify(pair.public.encoded, byteArrayOf(1), byteArrayOf(1)))
        assertThrows(IllegalArgumentException::class.java) { Ecdsa.publicKey(pair.public.encoded) }
    }
}
