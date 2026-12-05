package pl.cherryjuice.otc.crypto

import java.math.BigInteger
import java.security.AlgorithmParameters
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.PublicKey
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.X509EncodedKeySpec
import org.bouncycastle.asn1.ASN1Encoding
import org.bouncycastle.asn1.ASN1Integer
import org.bouncycastle.asn1.ASN1Primitive
import org.bouncycastle.asn1.ASN1Sequence
import org.bouncycastle.asn1.DERSequence

/** OTC v1: SHA256withECDSA over the original canonical message, not its hash. */
object Ecdsa {
    private val n = BigInteger("FFFFFFFF00000000FFFFFFFFFFFFFFFFBCE6FAADA7179E84F3B9CAC2FC632551", 16)
    private val params by lazy {
        AlgorithmParameters.getInstance("EC").apply {
            init(ECGenParameterSpec("secp256r1"))
        }.getParameterSpec(ECParameterSpec::class.java)
    }

    fun sha256(bytes: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(bytes)

    fun publicKey(spki: ByteArray): ECPublicKey {
        require(spki.size in 1..512)
        val key = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(spki)) as ECPublicKey
        requireP256(key)
        require(key.encoded.contentEquals(spki)) { "Noncanonical SPKI" }
        return key
    }

    fun requireP256(key: PublicKey) {
        require(key is ECPublicKey)
        val p = key.params
        require(p.curve == params.curve && p.generator == params.generator &&
            p.order == n && p.cofactor == params.cofactor) { "Not P-256" }
    }

    private fun decode(der: ByteArray): Pair<BigInteger, BigInteger> {
        require(der.size in 8..72)
        val seq = ASN1Sequence.getInstance(ASN1Primitive.fromByteArray(der))
        require(seq.size() == 2 && seq.getEncoded(ASN1Encoding.DER).contentEquals(der))
        val r = ASN1Integer.getInstance(seq.getObjectAt(0)).value
        val s = ASN1Integer.getInstance(seq.getObjectAt(1)).value
        require(r.signum() > 0 && r < n && s.signum() > 0 && s < n)
        return r to s
    }

    fun normalize(der: ByteArray): ByteArray {
        val (r, s) = decode(der)
        return DERSequence(arrayOf(ASN1Integer(r), ASN1Integer(minOf(s, n - s))))
            .getEncoded(ASN1Encoding.DER)
    }

    fun verify(spki: ByteArray, message: ByteArray, der: ByteArray): Boolean = try {
        require(normalize(der).contentEquals(der)) { "High-S signature" }
        Signature.getInstance("SHA256withECDSA").run {
            initVerify(publicKey(spki))
            update(message)
            verify(der)
        }
    } catch (_: Exception) { false }
}
