package pl.cherryjuice.otc.ui

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import pl.cherryjuice.otc.attestation.HardwareProfile
import pl.cherryjuice.otc.attestation.UsageLimitEvidence.*
import java.util.concurrent.CancellationException

class ActivationPreflightTest {
    @Test fun strongBoxWinsWithoutTryingTee() = runBlocking {
        val attempts = mutableListOf<HardwareProfile>()
        val chosen = ActivationPreflight(true).selectStrongest { attempts.add(it); ATTESTED }
        assertEquals(LocalCompatibility(HardwareProfile.STRONGBOX, ATTESTED), chosen)
        assertEquals(listOf(HardwareProfile.STRONGBOX), attempts)
    }

    @Test fun missingAttestationFailsAndHardwareBeatsSoftware() = runBlocking {
        assertNull(ActivationPreflight(true).selectStrongest { ATTESTATION_LIMIT_NOT_EXPOSED })
        assertEquals(LocalCompatibility(HardwareProfile.TEE, ATTESTED),
            ActivationPreflight(true).selectStrongest { if(it==HardwareProfile.STRONGBOX) SOFTWARE_ENFORCED else ATTESTED })
        assertEquals(LocalCompatibility(HardwareProfile.STRONGBOX, SOFTWARE_ENFORCED),
            ActivationPreflight(true).selectStrongest { SOFTWARE_ENFORCED })
    }

    @Test fun teeMustIndependentlyPassAfterStrongBoxFailure() = runBlocking {
        val attempts = mutableListOf<HardwareProfile>()
        val chosen = ActivationPreflight(true).selectStrongest {
            attempts.add(it)
            if (it == HardwareProfile.STRONGBOX) error("Unavailable")
            ATTESTED
        }
        assertEquals(LocalCompatibility(HardwareProfile.TEE, ATTESTED), chosen)
        assertEquals(listOf(HardwareProfile.STRONGBOX, HardwareProfile.TEE), attempts)
    }

    @Test fun bothFailuresMeanIncompatibleNotSoftwareFallback() = runBlocking {
        assertNull(ActivationPreflight(true).selectStrongest { error("Unavailable") })
        assertNull(ActivationPreflight(true).selectStrongest { INVALID })
    }

    @Test fun invalidStrongBoxEvidenceIsNotAccepted() = runBlocking {
        val chosen = ActivationPreflight(true).selectStrongest {
            if (it == HardwareProfile.STRONGBOX) INVALID else ATTESTED
        }
        assertEquals(HardwareProfile.TEE, chosen?.profile)
    }

    @Test fun missingSecureLockPreventsProbe() = runBlocking {
        var attempted = false
        assertNull(ActivationPreflight(false).selectStrongest { attempted = true; ATTESTED })
        assertFalse(attempted)
    }

    @Test fun cancellationNeverTriggersDowngrade() = runBlocking {
        val attempts = mutableListOf<HardwareProfile>()
        try {
            ActivationPreflight(true).selectStrongest {
                attempts.add(it)
                throw CancellationException("Cancelled")
            }
            fail("Expected cancellation")
        } catch (_: CancellationException) {}
        assertEquals(listOf(HardwareProfile.STRONGBOX), attempts)
    }
}
