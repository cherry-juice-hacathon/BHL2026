package pl.cherryjuice.otc.issuer

import org.junit.Assert.*
import org.junit.Test
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.BasicConstraints
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.math.BigInteger
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.Date
import pl.cherryjuice.otc.crypto.Ecdsa
import pl.cherryjuice.otc.attestation.*
import pl.cherryjuice.otc.protocol.*

class TrustVerifierTest {
    private fun pair()=KeyPairGenerator.getInstance("EC").apply{initialize(ECGenParameterSpec("secp256r1"))}.generateKeyPair()
    private fun sign(key:KeyPair,msg:ByteArray)=bytes(Ecdsa.normalize(Signature.getInstance("SHA256withECDSA").run{
        initSign(key.private);update(msg);sign()
    }))
    private val issuer=pair()
    private val root=pair()
    private val network=Bytes.of(ByteArray(32){7})
    private val name=X500Name("CN=Fixture")
    private val now=System.currentTimeMillis()
    private val rootDer=JcaX509CertificateConverter().getCertificate(
        JcaX509v3CertificateBuilder(name,BigInteger.ONE,Date(now-100000),Date(now+100000),name,root.public)
            .addExtension(Extension.basicConstraints,true,BasicConstraints(1))
            .build(JcaContentSignerBuilder("SHA256withECDSA").build(root.private))).encoded
    private val pin=Bytes.of(issuer.public.encoded)
    private val policy=record(uint(1),uint(20000),uint(8),uint(50000),uint(262144),uint(128),uint(8),
        uint(604800),uint(65536),uint(86400))
    private fun pkg(key:KeyPair=issuer,net:Bytes=network,duplicates:Boolean=false, rules:List<Cbor> = emptyList(), revoked:List<Cbor> = emptyList()):ByteArray {
        val signed=record(policy,sign(issuer,ProtocolIds.policyMessage(ProtocolIds.policyHash(policy))))
        val roots=Cbor.Arr(if(duplicates)listOf(bytes(rootDer),bytes(rootDer)) else listOf(bytes(rootDer)))
        val body=record(uint(1),Cbor.Bstr(net),uint(100),Cbor.Arr(listOf(Cbor.Bstr(pin))),roots,signed,
            Cbor.Arr(rules.sortedBy { Bytes.of(CborCodec.encode(it)) }),Cbor.Arr(emptyList()),Cbor.Arr(revoked.sortedBy { Bytes.of(CborCodec.encode(it)) }),Cbor.Arr(emptyList()),Cbor.Arr(emptyList()))
        return CborCodec.encode(record(body,sign(key,ProtocolIds.trustMessage(ProtocolIds.trustId(body)))))
    }
    private val verifier=TrustVerifier(IssuerConfig(network,pin,202601,emptySet()))
    @Test fun validPinnedPackage() {
        val trust=verifier.verify(pkg())
        assertEquals(1uL,trust.snapshot.version)
        assertFalse(trust.stale(100uL))
        assertTrue(trust.stale(604901uL))
    }
    @Test fun signedVariantRulesAndRevocations() {
        val model=ModelProfile("brand","model",HardwareProfile.TEE)
        fun rule(usage:Int,enabled:Int)=record(Cbor.Text("brand"),Cbor.Text("model"),Cbor.Arr(listOf(uint(1))),uint(enabled),uint(usage),uint(1))
        val revoke=record(Cbor.Text("brand"),Cbor.Text("model"),uint(1),uint(2))
        val rules=listOf(rule(1,1),rule(2,0))
        val policy=verifier.verify(pkg(rules=rules,revoked=listOf(revoke))).snapshot.attestationPolicy
        assertTrue(policy.permits(model,ProofAge.NEW_KEY,UsageLimitEvidence.ATTESTED))
        assertFalse(policy.permits(model,ProofAge.HISTORICAL,UsageLimitEvidence.SOFTWARE_ENFORCED))
        assertFalse(policy.permits(model.copy(profile=HardwareProfile.STRONGBOX),ProofAge.NEW_KEY,UsageLimitEvidence.ATTESTED))
    }
    @Test fun legacySignedRulesRemainReadable() {
        val m=ModelProfile("brand","model",HardwareProfile.TEE)
        val legacy=record(Cbor.Text("brand"),Cbor.Text("model"),Cbor.Arr(listOf(uint(1))),uint(1))
        val v=TrustVerifier(IssuerConfig(network,pin,202601,setOf(m)))
        val policy=v.verify(pkg(rules=listOf(legacy))).snapshot.attestationPolicy
        assertTrue(policy.permits(m,ProofAge.NEW_KEY,UsageLimitEvidence.ATTESTED))
        assertTrue(policy.permits(m,ProofAge.NEW_KEY,UsageLimitEvidence.SOFTWARE_ENFORCED))
    }
    @Test(expected=IllegalArgumentException::class) fun forgedIssuerRejected(){verifier.verify(pkg(key=pair()))}
    @Test(expected=IllegalArgumentException::class) fun foreignNetworkRejected(){verifier.verify(pkg(net=Bytes.of(ByteArray(32))))}
    @Test(expected=IllegalArgumentException::class) fun duplicateRootsRejected(){verifier.verify(pkg(duplicates=true))}
}
