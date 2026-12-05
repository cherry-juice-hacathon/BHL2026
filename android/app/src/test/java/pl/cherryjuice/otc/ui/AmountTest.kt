package pl.cherryjuice.otc.ui

import org.junit.Assert.*
import org.junit.Test

class AmountTest {
    @Test fun parsesExactMinorUnits() {
        assertEquals(3000uL,WalletActivity.parseAmount("30,00"))
        assertEquals(150uL,WalletActivity.parseAmount("1.5"))
        assertEquals(1uL,WalletActivity.parseAmount("0,01"))
    }
    @Test(expected=IllegalArgumentException::class) fun rejectsZero() { WalletActivity.parseAmount("0") }
    @Test(expected=IllegalArgumentException::class) fun rejectsFractionalMinorUnit() { WalletActivity.parseAmount("1.001") }
}
