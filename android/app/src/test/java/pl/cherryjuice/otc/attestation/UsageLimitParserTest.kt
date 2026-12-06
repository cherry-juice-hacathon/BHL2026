package pl.cherryjuice.otc.attestation

import org.bouncycastle.asn1.*
import org.junit.Assert.*
import org.junit.Test

class UsageLimitParserTest {
    private val empty = DERSequence()
    private fun tag(value: ASN1Encodable) = DERTaggedObject(true, 405, value)
    private fun classify(vararg hardware: ASN1Encodable) =
        UsageLimitParser.classify(empty, DERSequence(hardware))

    @Test fun omittedTagIsUnknownNotInvalidOrAttested() {
        assertEquals(UsageLimitEvidence.ATTESTATION_LIMIT_NOT_EXPOSED, classify())
        assertEquals(UsageLimitEvidence.ATTESTATION_LIMIT_NOT_EXPOSED,
            classify(DERTaggedObject(true, 706, ASN1Integer(202601L))))
    }
    @Test fun unknownEncodingIsNotVerified() {
        assertEquals(UsageLimitEvidence.INVALID, classify(tag(DEROctetString(byteArrayOf(1)))))
    }
    @Test fun explicitHardwareOneIsAttested() {
        assertEquals(UsageLimitEvidence.ATTESTED, classify(tag(ASN1Integer(1L))))
    }
    @Test fun explicitWrongCountAndDuplicatesAreInvalid() {
        assertEquals(UsageLimitEvidence.INVALID, classify(tag(ASN1Integer(2L))))
        assertEquals(UsageLimitEvidence.INVALID, classify(tag(ASN1Integer(0L))))
        assertEquals(UsageLimitEvidence.INVALID, classify(tag(ASN1Integer(1L)), tag(ASN1Integer(1L))))
    }
    @Test fun softwareEnforcedOnePassesAsFallback() {
        val one=tag(ASN1Integer(1L))
        assertEquals(UsageLimitEvidence.SOFTWARE_ENFORCED, UsageLimitParser.classify(DERSequence(one), empty))
        assertEquals(UsageLimitEvidence.INVALID, UsageLimitParser.classify(DERSequence(one), DERSequence(one)))
        assertEquals(UsageLimitEvidence.INVALID, UsageLimitParser.classify(DERSequence(arrayOf<ASN1Encodable>(one,one)), empty))
        assertEquals(UsageLimitEvidence.INVALID, UsageLimitParser.classify(DERSequence(tag(ASN1Integer(2L))), empty))
    }
}
