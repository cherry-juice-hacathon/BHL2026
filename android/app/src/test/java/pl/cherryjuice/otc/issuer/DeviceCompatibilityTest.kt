package pl.cherryjuice.otc.issuer
import org.junit.Assert.*
import org.junit.Test
import pl.cherryjuice.otc.protocol.*
import pl.cherryjuice.otc.proof.*
class DeviceCompatibilityTest {
    @Test fun onlyExplicitBinaryVerdictsAreAccepted() {
        assertTrue(DeviceCompatibility.parseVerdict(encode(record(uint(1)))))
        assertFalse(DeviceCompatibility.parseVerdict(encode(record(uint(0)))))
        assertTrue(runCatching{DeviceCompatibility.parseVerdict(encode(record(uint(2))))}.isFailure)
        assertTrue(runCatching{DeviceCompatibility.parseVerdict(encode(record(uint(1),uint(0))))}.isFailure)
    }
}
