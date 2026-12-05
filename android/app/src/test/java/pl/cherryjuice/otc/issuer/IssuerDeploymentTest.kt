package pl.cherryjuice.otc.issuer

import org.junit.Assert.*
import org.junit.Test
import pl.cherryjuice.otc.attestation.HardwareProfile
import pl.cherryjuice.otc.crypto.Ecdsa
import pl.cherryjuice.otc.protocol.*

class IssuerDeploymentTest {
    @Test fun bundledDeploymentUsesProvidedPublicPins() {
        val config = IssuerDeployment.setup(" Ala ", HardwareProfile.STRONGBOX)
        assertEquals("https://unplugpay.p4tkry.pl", config.url)
        assertEquals("Ala", config.pseudonym)
        assertEquals(HardwareProfile.STRONGBOX, config.profile)
        assertEquals(202601, config.minOsPatch)
        assertEquals(IssuerDeployment.NETWORK_HEX,
            config.networkId.copy().joinToString("") { "%02x".format(it.toInt() and 255) })
        assertEquals(IssuerDeployment.SPKI_SHA256,
            Ecdsa.sha256(config.issuerSpki.copy()).joinToString("") { "%02x".format(it.toInt() and 255) })
        assertTrue(IssuerDeployment.matches(config))
    }

    @Test fun automaticSyncNeverTargetsDifferentStoredIssuer() {
        val config = IssuerDeployment.setup("Ala", HardwareProfile.TEE)
        assertFalse(IssuerDeployment.matches(config.copy(url = "https://example.org")))
        assertFalse(IssuerDeployment.matches(config.copy(networkId = Bytes.of(ByteArray(32)))))
        assertFalse(IssuerDeployment.matches(config.copy(issuerSpki = Bytes.of(ByteArray(91)))))
    }

    @Test fun trustEndpointUsesCanonicalCborByteString() {
        val payload = byteArrayOf(1, 2, 3)
        assertArrayEquals(payload, IssuerSync.unwrapTrust(CborCodec.encode(bytes(payload))))
        assertTrue(runCatching { IssuerSync.unwrapTrust(CborCodec.encode(record())) }.isFailure)
        assertTrue(runCatching { IssuerSync.unwrapTrust(byteArrayOf(0x43, 1, 2)) }.isFailure)
    }
}
