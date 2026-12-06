package pl.cherryjuice.otc.attestation

import org.junit.Assert.*
import org.junit.Test
import org.bouncycastle.asn1.*
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.BasicConstraints
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.KeyUsage
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.spec.ECGenParameterSpec
import java.security.cert.X509Certificate
import java.util.Date

/** Synthetic certificates only: never trust these roots on a real device. */
class AttestationVerifierTest {
    private val now = 1_800_000_000_000L
    private val challenge = ByteArray(32) { 7 }
    private val model = ModelProfile("test-brand", "test-model", HardwareProfile.TEE)
    private fun pair() = KeyPairGenerator.getInstance("EC").apply {
        initialize(ECGenParameterSpec("secp256r1"))
    }.generateKeyPair()
    private val rootKey = pair()
    private val rootName = X500Name("CN=Fixture Root")
    private val root = JcaX509CertificateConverter().getCertificate(
        JcaX509v3CertificateBuilder(rootName, BigInteger.ONE, Date(now-100000),
            Date(now+100000), rootName, rootKey.public)
            .addExtension(Extension.basicConstraints, true, BasicConstraints(1))
            .addExtension(Extension.keyUsage, true, KeyUsage(KeyUsage.keyCertSign))
            .build(JcaContentSignerBuilder("SHA256withECDSA").build(rootKey.private)))

    private fun i(value: Int) = ASN1Integer(value.toLong())
    private fun tag(id: Int, value: ASN1Encodable) = DERTaggedObject(true, id, value)
    private fun fixture(hardwareLimit: Boolean = true, expired: Boolean = false,
                        level: Int = 1, locked: Boolean = true, serial: Long = 2,
                        omitLimit: Boolean = false): KeyAttestation {
        val leafKey = pair()
        val sw = if (hardwareLimit || omitLimit) emptyArray<ASN1Encodable>() else arrayOf<ASN1Encodable>(tag(405,i(1)))
        val hw = mutableListOf<ASN1Encodable>(
            tag(1, DERSet(i(2))), tag(2,i(3)), tag(3,i(256)), tag(5,DERSet(i(4))),
            tag(10,i(1)), tag(702,i(0)), tag(704, DERSequence(arrayOf<ASN1Encodable>(
                DEROctetString(ByteArray(32)), if (locked) ASN1Boolean.TRUE else ASN1Boolean.FALSE,
                ASN1Enumerated(0), DEROctetString(ByteArray(32))))),
            tag(706,i(202601)), tag(710,DEROctetString("test-brand".toByteArray())),
            tag(717,DEROctetString("test-model".toByteArray())))
        if (hardwareLimit && !omitLimit) hw.add(tag(405,i(1)))
        val description = DERSequence(arrayOf<ASN1Encodable>(i(300), ASN1Enumerated(level),
            i(300), ASN1Enumerated(level), DEROctetString(challenge), DEROctetString(ByteArray(0)),
            DERSequence(sw), DERSequence(hw.toTypedArray())))
        val leaf = JcaX509CertificateConverter().getCertificate(
            JcaX509v3CertificateBuilder(rootName, BigInteger.valueOf(serial), Date(now-50000),
                Date(if (expired) now-1000 else now+50000), X500Name("CN=Fixture Coin"), leafKey.public)
                .addExtension(Extension.basicConstraints, true, BasicConstraints(false))
                .addExtension(Extension.keyUsage, true, KeyUsage(KeyUsage.digitalSignature))
                .addExtension(ASN1ObjectIdentifier(AttestationVerifier.OID), false, description)
                .build(JcaContentSignerBuilder("SHA256withECDSA").build(rootKey.private)))
        return KeyAttestation(leafKey.public.encoded, listOf(leaf.encoded, root.encoded), challenge.copyOf())
    }

    private fun verifier(newKeys: Boolean = true, revoked: Boolean = false, qualified: Boolean = true,
                         serials: Set<BigInteger> = emptySet(), roots: Set<X509Certificate> = setOf(root)) =
        AttestationVerifier(AttestationPolicy(roots, listOf(ModelRule(model,newKeys,qualified,UsageLimitEvidence.ATTESTED), ModelRule(model,newKeys,qualified,UsageLimitEvidence.SOFTWARE_ENFORCED)),
            revokedSerials = serials, revokedVariants = if (revoked) setOf(model to UsageLimitEvidence.ATTESTED, model to UsageLimitEvidence.SOFTWARE_ENFORCED) else emptySet(),
            minOsPatch = 202601))

    private fun reject(block: () -> Unit) {
        try { block(); fail("Expected rejection") } catch (_: Exception) { /* fail closed */ }
    }

    @Test fun validHardwareProof() {
        assertEquals(model, verifier().verify(fixture(), challenge, ProofAge.NEW_KEY, now).identity)
    }

    @Test fun acceptsSoftwareLimitAsExperimentalInAllAges() {
        for(age in ProofAge.entries) {
            val result=verifier().verify(fixture(hardwareLimit = false), challenge, age, now)
            assertEquals(UsageLimitEvidence.SOFTWARE_ENFORCED,result.usageLimit)
            assertTrue(result.experimental)
        }
    }

    @Test fun exactProfileAnd405ModeAreIndependent() {
        val strong=model.copy(profile=HardwareProfile.STRONGBOX)
        val rules=listOf(ModelRule(model,true,true,UsageLimitEvidence.ATTESTED),
            ModelRule(model,false,true,UsageLimitEvidence.SOFTWARE_ENFORCED),
            ModelRule(strong,false,true,UsageLimitEvidence.ATTESTED),
            ModelRule(strong,false,true,UsageLimitEvidence.SOFTWARE_ENFORCED))
        val policy=AttestationPolicy(setOf(root),rules,minOsPatch=202601)
        val v=AttestationVerifier(policy)
        assertEquals(UsageLimitEvidence.ATTESTED,v.verify(fixture(),challenge,ProofAge.NEW_KEY,now).usageLimit)
        reject { v.verify(fixture(hardwareLimit=false),challenge,ProofAge.NEW_KEY,now) }
        reject { v.verify(fixture(level=2),challenge,ProofAge.NEW_KEY,now) }
        reject { v.verify(fixture(level=2,hardwareLimit=false),challenge,ProofAge.NEW_KEY,now) }
        assertEquals(UsageLimitEvidence.SOFTWARE_ENFORCED,v.verify(fixture(hardwareLimit=false),challenge,ProofAge.HISTORICAL,now).usageLimit)
        val revoked=AttestationVerifier(AttestationPolicy(setOf(root),rules,minOsPatch=202601,
            revokedVariants=setOf(model to UsageLimitEvidence.SOFTWARE_ENFORCED)))
        reject { revoked.verify(fixture(hardwareLimit=false),challenge,ProofAge.HISTORICAL,now) }
        assertEquals(model,revoked.verify(fixture(),challenge,ProofAge.NEW_KEY,now).identity)
    }

    @Test fun rejectsSoftwareKeyAndUnlockedDevice() {
        reject { verifier().verify(fixture(level = 0), challenge, ProofAge.NEW_KEY, now) }
        reject { verifier().verify(fixture(locked = false), challenge, ProofAge.NEW_KEY, now) }
    }

    @Test fun missingLimitStillFailsPinnedIssuerVerification() {
        for (age in ProofAge.entries) {
            try {
                verifier().verify(fixture(omitLimit = true), challenge, age, now)
                fail("Issuer must reject absent limit evidence in every mode")
            } catch (e: UsageLimitException) {
                assertEquals(UsageLimitEvidence.ATTESTATION_LIMIT_NOT_EXPOSED, e.evidence)
            }
        }
    }

    @Test fun historicalRulesAndRevocation() {
        val p = fixture(expired = true)
        reject { verifier().verify(p, challenge, ProofAge.NEW_KEY, now) }
        assertEquals(model, verifier(newKeys = false).verify(p, challenge, ProofAge.HISTORICAL, now).identity)
        reject { verifier(newKeys = false).verify(fixture(), challenge, ProofAge.NEW_KEY, now) }
        reject { verifier(revoked = true).verify(p, challenge, ProofAge.HISTORICAL, now) }
        reject { verifier(serials = setOf(BigInteger.TWO)).verify(p, challenge, ProofAge.HISTORICAL, now) }
        reject { verifier(qualified = false).verify(p, challenge, ProofAge.HISTORICAL, now) }
    }

    @Test fun rejectsChallengeSpkiAndDuplicateCert() {
        val p = fixture()
        reject { verifier().verify(p, ByteArray(32), ProofAge.NEW_KEY, now) }
        reject { verifier().verify(p.copy(spki=pair().public.encoded), challenge, ProofAge.NEW_KEY, now) }
        reject { verifier().verify(p.copy(chainDer=p.chainDer + p.chainDer.last()), challenge, ProofAge.NEW_KEY, now) }
    }
}
