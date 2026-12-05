package pl.cherryjuice.otc.ui

import android.app.KeyguardManager
import android.content.Intent
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import pl.cherryjuice.otc.attestation.HardwareProfile
import pl.cherryjuice.otc.attestation.UsageLimitEvidence

/** Opt-in interactive test: requires a physical SM-S911B with secure screen lock.
 * Approve the system authentication prompt; no wallet or real coin is created.
 */
@RunWith(AndroidJUnit4::class)
class HardwareCompatibilityDeviceTest {
    @Test fun samsungStrongBoxMissingTagRemainsLocallyCompatible() = runBlocking {
        val instrumentation=InstrumentationRegistry.getInstrumentation()
        assumeTrue("Opt-in: -e otcHardwareProbe true",
            InstrumentationRegistry.getArguments().getString("otcHardwareProbe")=="true")
        assumeTrue(Build.MODEL.equals("SM-S911B",ignoreCase=true))
        val context=instrumentation.targetContext
        check(requireNotNull(context.getSystemService(KeyguardManager::class.java)).isDeviceSecure)
        val activity=instrumentation.startActivitySync(Intent(context,WalletActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as WalletActivity
        try {
            val result=withTimeout(180_000) {
                val preflight=ActivationPreflight(true)
                preflight.selectStrongest { profile -> preflight.probe(activity,profile) }
            }
            assertNotNull("StrongBox must pass an authenticated first signature and a genuine exhaustion check",result)
            assertEquals(HardwareProfile.STRONGBOX,result?.profile)
            // A firmware update may expose the tag. Both states are legitimate local evidence;
            // the parser JVM tests cover the exact absent-tag case deterministically.
            assertTrue(result?.limit in setOf(UsageLimitEvidence.ATTESTATION_LIMIT_NOT_EXPOSED,
                UsageLimitEvidence.ATTESTED))
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
        }
    }
}
