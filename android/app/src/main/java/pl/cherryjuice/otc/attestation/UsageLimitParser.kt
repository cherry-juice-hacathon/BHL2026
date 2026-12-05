package pl.cherryjuice.otc.attestation

import org.bouncycastle.asn1.*

/** Evidence status, not a claim that hardware enforces the limit.
 * Missing/unrecognized encoding is never equivalent to a verified hardware limit.
 */
enum class UsageLimitEvidence {
    ATTESTED,
    ATTESTATION_LIMIT_NOT_EXPOSED,
    INVALID
}

class UsageLimitException(val evidence: UsageLimitEvidence) : IllegalArgumentException(
    if (evidence == UsageLimitEvidence.ATTESTATION_LIMIT_NOT_EXPOSED)
        "Brak wymaganego pola w atestacji emitenta"
    else "Nieprawidłowy limit użycia klucza w atestacji"
)

object UsageLimitParser {
    fun classify(software: ASN1Encodable, hardware: ASN1Encodable): UsageLimitEvidence {
        fun find(value: ASN1Encodable): List<ASN1TaggedObject> {
            val seq = ASN1Sequence.getInstance(value)
            return (0 until seq.size()).map { ASN1TaggedObject.getInstance(seq.getObjectAt(it)) }
                .filter { it.tagNo == 405 }
        }
        // A software-enforced limit or duplicate tag is an explicit rejection.
        val sw = find(software)
        val hw = find(hardware)
        if (sw.isNotEmpty() || hw.size > 1) return UsageLimitEvidence.INVALID
        if (hw.isEmpty()) return UsageLimitEvidence.ATTESTATION_LIMIT_NOT_EXPOSED
        val tag = hw.single()
        if (tag.tagClass != BERTags.CONTEXT_SPECIFIC || !tag.isExplicit)
            return UsageLimitEvidence.ATTESTATION_LIMIT_NOT_EXPOSED
        val value = tag.explicitBaseObject.toASN1Primitive() as? ASN1Integer
            ?: return UsageLimitEvidence.ATTESTATION_LIMIT_NOT_EXPOSED
        return if (value.value == java.math.BigInteger.ONE) UsageLimitEvidence.ATTESTED
        else UsageLimitEvidence.INVALID
    }
}
