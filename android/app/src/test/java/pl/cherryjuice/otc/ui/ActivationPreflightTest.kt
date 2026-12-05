package pl.cherryjuice.otc.ui

import org.junit.Assert.*
import org.junit.Test
import pl.cherryjuice.otc.attestation.HardwareProfile

class ActivationPreflightTest {
    private val ready = ActivationPreflight(true, true, true, false, true)

    @Test fun explicitProfileMayContinueToRegistration() {
        assertNull(ready.failure(HardwareProfile.STRONGBOX))
        assertNull(ready.failure(HardwareProfile.TEE))
        assertNull(ready.copy(singleUse=false, limitedUse=true).failure(HardwareProfile.TEE))
    }

    @Test fun registrationRequiresConnectivityAndLock() {
        assertNotNull(ready.copy(online=false).failure(HardwareProfile.STRONGBOX))
        assertNotNull(ready.copy(secureLock=false).failure(HardwareProfile.STRONGBOX))
    }

    @Test fun noSilentDowngradeOrSoftwareFallback() {
        assertNotNull(ready.copy(strongBox=false).failure(HardwareProfile.STRONGBOX))
        assertNull(ready.copy(strongBox=false).failure(HardwareProfile.TEE))
        assertNull(ready.copy(singleUse=false, limitedUse=false).failure(HardwareProfile.TEE))
        assertNull(ready.copy(singleUse=false, limitedUse=false).failure(HardwareProfile.STRONGBOX))
    }
}
