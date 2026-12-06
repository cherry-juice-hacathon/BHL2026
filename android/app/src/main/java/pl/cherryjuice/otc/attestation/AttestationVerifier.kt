package pl.cherryjuice.otc.attestation

import pl.cherryjuice.otc.crypto.Ecdsa
import java.io.ByteArrayInputStream
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.security.cert.*
import java.util.Date
import org.bouncycastle.asn1.*

/** Restricted Android attestation path verifier. No network or ambient system trust store. */
class AttestationVerifier(private val policy: AttestationPolicy) {
    companion object { const val OID = "1.3.6.1.4.1.11129.2.1.17" }

    fun verify(proof: KeyAttestation, expectedChallenge: ByteArray, age: ProofAge,
               nowMillis: Long = System.currentTimeMillis()): VerifiedAttestation {
        require(expectedChallenge.size == 32 && proof.challenge.contentEquals(expectedChallenge))
        Ecdsa.publicKey(proof.spki)
        require(proof.chainDer.size in 1..policy.maxCertificates)
        val factory = CertificateFactory.getInstance("X.509")
        val chain = proof.chainDer.map { bytes ->
            require(bytes.size in 1..32768)
            val cert = factory.generateCertificate(ByteArrayInputStream(bytes)) as X509Certificate
            require(cert.encoded.contentEquals(bytes)) { "Noncanonical certificate" }
            cert
        }
        require(chain.distinct().size == chain.size)
        val root = policy.roots.singleOrNull { it == chain.last() }
            ?: throw IllegalArgumentException("Unpinned root")
        require(chain.size >= 2)
        require(chain.none { it.serialNumber in policy.revokedSerials }) { "Revoked attestation certificate" }

        // The root-most occurrence is authoritative; appended subordinate attestations are rejected.
        val leaf = chain.asReversed().firstOrNull { it.getExtensionValue(OID) != null }
            ?: throw IllegalArgumentException("No Android attestation")
        require(leaf == chain.first() && leaf != root && leaf.basicConstraints < 0)
        require(leaf.publicKey.encoded.contentEquals(proof.spki))
        require(leaf.keyUsage?.getOrNull(0) != false)

        validatePath(chain, root, age, nowMillis, factory)

        val wrapped = ASN1OctetString.getInstance(ASN1Primitive.fromByteArray(leaf.getExtensionValue(OID)))
        val description = ASN1Sequence.getInstance(ASN1Primitive.fromByteArray(wrapped.octets))
        require(description.size() == 8)
        val profile = HardwareProfile.entries.singleOrNull {
            it.securityLevel == ASN1Enumerated.getInstance(description.getObjectAt(1)).intValueExact()
        } ?: throw IllegalArgumentException("Software attestation")
        require(ASN1Enumerated.getInstance(description.getObjectAt(3)).intValueExact() == profile.securityLevel)
        require(ASN1OctetString.getInstance(description.getObjectAt(4)).octets.contentEquals(expectedChallenge))
        val usage = UsageLimitParser.classify(description.getObjectAt(6), description.getObjectAt(7))
        if (!usage.accepted) throw UsageLimitException(usage)
        val software = tags(description.getObjectAt(6))
        val hardware = tags(description.getObjectAt(7))
        require((software.keys intersect hardware.keys).isEmpty()) { "Ambiguous authorization" }
        require(intSet(hardware, 1) == setOf(2)) // SIGN
        require(integer(hardware, 2) == 3 && integer(hardware, 3) == 256) // EC, 256 bits
        require(intSet(hardware, 5) == setOf(4)) // SHA-256
        require(integer(hardware, 10) == 1 && integer(hardware, 702) == 0) // P-256, GENERATED
        val boot = ASN1Sequence.getInstance(hardware.getValue(704))
        require(boot.size() in 3..4)
        require(ASN1Boolean.getInstance(boot.getObjectAt(1)).isTrue) { "Verified boot required" }
        require(ASN1Enumerated.getInstance(boot.getObjectAt(2)).intValueExact() == 0) { "Verified boot required" }
        val model = ModelProfile(utf8(hardware, 710), utf8(hardware, 717), profile)
        policy.rejectionReason(model, age, usage)?.let { throw AttestationPolicyException(it) }
        val patch = integer(hardware, 706)
        require(patch >= policy.minOsPatch) { "OS patch below minimum" }
        if (policy.minVendorPatch > 0) require(integer(hardware, 718) >= policy.minVendorPatch) { "Vendor patch below minimum" }
        if (policy.minBootPatch > 0) require(integer(hardware, 719) >= policy.minBootPatch) { "Boot patch below minimum" }
        return VerifiedAttestation(model, patch, policy.isExperimental(model,usage) || usage == UsageLimitEvidence.SOFTWARE_ENFORCED, usage)
    }

    private fun validatePath(chain: List<X509Certificate>, root: X509Certificate,
                             age: ProofAge, now: Long, factory: CertificateFactory) {
        // Enforce a narrow path profile in both modes. Unknown critical extensions and name/policy
        // constraints are not silently ignored in historical mode.
        val allowedCritical = setOf("2.5.29.15", "2.5.29.19", "2.5.29.14", "2.5.29.35")
        val unsupportedConstraints = setOf("2.5.29.30", "2.5.29.33", "2.5.29.36", "2.5.29.54")
        val allowedSignatures = setOf("1.2.840.10045.4.3.2", "1.2.840.10045.4.3.3",
            "1.2.840.10045.4.3.4", "1.2.840.113549.1.1.11", "1.2.840.113549.1.1.12",
            "1.2.840.113549.1.1.13")
        chain.forEachIndexed { index, cert ->
            require(cert.sigAlgOID in allowedSignatures)
            when (val key = cert.publicKey) {
                is java.security.interfaces.RSAPublicKey -> require(key.modulus.bitLength() >= 2048)
                is java.security.interfaces.ECPublicKey -> require(key.params.order.bitLength() >= 256)
                else -> throw IllegalArgumentException("Unsupported certificate key")
            }
            require(cert.criticalExtensionOIDs.orEmpty().all { it in allowedCritical })
            require(unsupportedConstraints.none { cert.getExtensionValue(it) != null })
            if (index > 0) {
                require(cert.basicConstraints >= index - 1) { "Invalid CA/path length" }
                require(cert.keyUsage?.getOrNull(5) != false) { "CA cannot sign" }
            }
            if (index < chain.lastIndex) {
                val issuer = chain[index + 1]
                require(cert.issuerX500Principal == issuer.subjectX500Principal)
                cert.verify(issuer.publicKey)
            }
        }
        if (age == ProofAge.NEW_KEY) {
            // Choose one common instant within the configured clock tolerance for full PKIX.
            val low = chain.maxOf { it.notBefore.time }
            val high = chain.minOf { it.notAfter.time }
            require(low <= high) { "Attestation certificate validity" }
            val time = now.coerceIn(low, high)
            require(time >= now - policy.clockSkewMillis && time <= now + policy.clockSkewMillis) { "Attestation certificate validity" }
            chain.forEach { it.checkValidity(Date(time)) }
            val params = PKIXParameters(setOf(TrustAnchor(root, null))).apply {
                isRevocationEnabled = false // issuer-supplied offline revocation list checked above
                date = Date(time)
            }
            CertPathValidator.getInstance("PKIX").validate(factory.generateCertPath(chain.dropLast(1)), params)
        }
        // Historical mode deliberately omits dates per §6.4; not general-purpose PKIX.
    }

    private fun tags(value: ASN1Encodable): Map<Int, ASN1Primitive> {
        val seq = ASN1Sequence.getInstance(value)
        val result = mutableMapOf<Int, ASN1Primitive>()
        for (i in 0 until seq.size()) {
            val tag = ASN1TaggedObject.getInstance(seq.getObjectAt(i))
            require(tag.tagClass == BERTags.CONTEXT_SPECIFIC && tag.isExplicit)
            require(result.put(tag.tagNo, tag.explicitBaseObject.toASN1Primitive()) == null)
        }
        return result
    }
    private fun integer(tags: Map<Int, ASN1Primitive>, id: Int) =
        ASN1Integer.getInstance(tags.getValue(id)).intValueExact()
    private fun intSet(tags: Map<Int, ASN1Primitive>, id: Int): Set<Int> {
        val set = ASN1Set.getInstance(tags.getValue(id))
        val values = (0 until set.size()).map { ASN1Integer.getInstance(set.getObjectAt(it)).intValueExact() }
        require(values.distinct().size == values.size)
        return values.toSet()
    }
    private fun utf8(tags: Map<Int, ASN1Primitive>, id: Int): String {
        val bytes = ASN1OctetString.getInstance(tags.getValue(id)).octets
        require(bytes.size in 1..256)
        return Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()
    }
}
