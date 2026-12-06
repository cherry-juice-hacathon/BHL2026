package pl.cherryjuice.otc.ui

import org.bouncycastle.asn1.*
import org.junit.Assert.*
import org.junit.Test
import pl.cherryjuice.otc.attestation.HardwareProfile

class AttestationPreflightTest {
    private val nonce=ByteArray(32){7}
    private fun integer(n:Int)=ASN1Integer(n.toLong())
    private fun tag(n:Int,v:ASN1Encodable)=DERTaggedObject(true,n,v)
    private fun fixture(limit:Int?=1,software:Boolean=false,patch:Int=202601,level:Int=2):ASN1Sequence {
        val hw=mutableListOf<ASN1Encodable>(
            tag(1,DERSet(integer(2))),tag(2,integer(3)),tag(3,integer(256)),
            tag(5,DERSet(integer(4))),tag(10,integer(1)),tag(702,integer(0)),
            tag(704,DERSequence(arrayOf<ASN1Encodable>(DEROctetString(ByteArray(32)),ASN1Boolean.TRUE,
                ASN1Enumerated(0),DEROctetString(ByteArray(32))))),
            tag(706,integer(patch)),tag(710,DEROctetString("Samsung".toByteArray())),
            tag(717,DEROctetString("SM-S911B".toByteArray())))
        val sw=mutableListOf<ASN1Encodable>()
        if(limit!=null)(if(software)sw else hw).add(tag(405,integer(limit)))
        return DERSequence(arrayOf<ASN1Encodable>(integer(300),ASN1Enumerated(level),integer(300),
            ASN1Enumerated(level),DEROctetString(nonce),DEROctetString(ByteArray(0)),
            DERSequence(sw.toTypedArray()),DERSequence(hw.toTypedArray())))
    }
    private fun report(desc:ASN1Sequence,profile:HardwareProfile=HardwareProfile.STRONGBOX)=
        ProfileReport(profile,AttestationPreflight.inspectDescription(desc,nonce,profile,202601))
    private fun limit(report:ProfileReport)=report.checks.single{it.label=="Limit jednego użycia (405)"}
    @Test fun missing405FailsButOtherChecksRemainVisible() {
        val result=report(fixture(limit=null))
        assertFalse(result.compatible)
        assertEquals(CheckState.FAIL,limit(result).state)
        assertTrue(limit(result).detail.contains("Brak tagu 405"))
        assertTrue(result.checks.any{it.label.contains("Verified Boot")&&it.state==CheckState.PASS})
        assertTrue(result.checks.any{it.label=="Algorytm EC (2)"&&it.state==CheckState.PASS})
    }
    @Test fun softwareLimitWarnsAndWrongLimitFails() {
        assertTrue(report(fixture(software=true)).compatible)
        assertEquals(CheckState.INFO,limit(report(fixture(software=true))).state)
        assertTrue(limit(report(fixture(software=true))).detail.contains("programowej"))
        assertFalse(report(fixture(limit=2)).compatible)
    }
    @Test fun validTagsPassAndOldPatchFails() {
        assertTrue(report(fixture()).compatible)
        assertFalse(report(fixture(patch=202501)).compatible)
    }
    @Test fun strongestPassingProfileOnly() {
        val strongBox=report(fixture())
        val tee=report(fixture(level=1),HardwareProfile.TEE)
        assertEquals(HardwareProfile.STRONGBOX,CompatibilityReport(emptyList(),listOf(strongBox,tee)).selected)
        val sw=report(fixture(software=true))
        assertEquals(HardwareProfile.TEE,CompatibilityReport(emptyList(),listOf(sw,tee)).selected)
        assertTrue(CompatibilityReport(emptyList(),listOf(sw)).softwareFallback)
        assertEquals(HardwareProfile.TEE,CompatibilityReport(emptyList(),listOf(report(fixture(limit=null)),tee)).selected)
        assertNull(CompatibilityReport(emptyList(),listOf(report(fixture(limit=null)),report(fixture(level=1,limit=null),HardwareProfile.TEE))).selected)
    }
}
