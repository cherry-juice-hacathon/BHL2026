package pl.cherryjuice.otc.ui
import org.junit.Assert.*
import org.junit.Test
import pl.cherryjuice.otc.payment.PaymentOutcome
import pl.cherryjuice.otc.protocol.Bytes

class PaymentScreenResultTest {
    private val id=Bytes.of(ByteArray(32))
    @Test fun onlyVerifiedEngineOutcomesMapToSuccess() {
        assertEquals(PaymentScreenKind.SENT,PaymentScreenResult.from(PaymentOutcome.Delivered(id),100uL).kind)
        assertEquals(PaymentScreenKind.RECEIVED,PaymentScreenResult.from(PaymentOutcome.Received(id)).kind)
        assertEquals(PaymentScreenKind.PENDING,PaymentScreenResult.from(PaymentOutcome.Pending(id)).kind)
        assertEquals(PaymentScreenKind.CANCELLED,PaymentScreenResult.from(PaymentOutcome.Cancelled).kind)
        assertEquals(PaymentScreenKind.ERROR,PaymentScreenResult.searchError("Brak urządzenia.").kind)
        assertEquals(PaymentScreenKind.ERROR,PaymentScreenResult.error("Przerwano połączenie.").kind)
    }
}
