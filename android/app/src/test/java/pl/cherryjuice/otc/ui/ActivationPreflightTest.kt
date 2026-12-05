package pl.cherryjuice.otc.ui

import org.junit.Assert.*
import org.junit.Test
import pl.cherryjuice.otc.attestation.HardwareProfile
import java.util.concurrent.CancellationException

class ActivationPreflightTest {
    @Test fun strongBoxWinsWithoutTryingTee() {
        val attempts = mutableListOf<HardwareProfile>()
        val chosen = ActivationPreflight(true).selectStrongest { attempts.add(it) }
        assertEquals(HardwareProfile.STRONGBOX, chosen)
        assertEquals(listOf(HardwareProfile.STRONGBOX), attempts)
    }

    @Test fun teeMustIndependentlyPassAfterStrongBoxFailure() {
        val attempts = mutableListOf<HardwareProfile>()
        val chosen = ActivationPreflight(true).selectStrongest {
            attempts.add(it)
            if (it == HardwareProfile.STRONGBOX) error("Unavailable")
        }
        assertEquals(HardwareProfile.TEE, chosen)
        assertEquals(listOf(HardwareProfile.STRONGBOX, HardwareProfile.TEE), attempts)
    }

    @Test fun bothFailuresMeanIncompatibleNotSoftwareFallback() {
        assertNull(ActivationPreflight(true).selectStrongest { error("Unavailable") })
    }

    @Test fun missingSecureLockPreventsProbe() {
        var attempted = false
        assertNull(ActivationPreflight(false).selectStrongest { attempted = true })
        assertFalse(attempted)
    }

    @Test fun cancellationNeverTriggersDowngrade() {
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
