package pl.cherryjuice.otc.issuer

import org.junit.Assert.*
import org.junit.Test
import pl.cherryjuice.otc.protocol.*

class PayuClientTest {
    private val pending=PendingTopup(Bytes.of(ByteArray(32){7}),1234uL)
    private fun response(state:String,url:String="",id:Bytes=pending.id,amount:ULong=pending.amount)=
        CborCodec.encode(record(Cbor.Bstr(id),Cbor.UInt(amount),Cbor.Text(state),Cbor.Text(url)))

    @Test fun exactPendingOrderAndSafeCheckout() {
        val url="https://merch-prod.snd.payu.com/pay/?orderId=TEST"
        val status=TopupStatus.parse(response("PENDING",url),pending)
        assertEquals(TopupState.PENDING,status.state)
        assertEquals(url,status.checkoutUrl)
        assertEquals("https://secure.snd.payu.com/pay/",TopupStatus.parse(response("PENDING","https://secure.snd.payu.com/pay/"),pending).checkoutUrl)
        assertEquals(TopupState.COMPLETED,TopupStatus.parse(response("COMPLETED"),pending).state)
        assertNull(TopupStatus.parse(response("CONSUMED"),pending).checkoutUrl)
    }

    @Test fun rejectUnboundOrdersAndNonSandboxUrls() {
        val bad=listOf("https://secure.payu.com/pay","http://secure.snd.payu.com/pay",
            "https://merch-prod.snd.payu.com.evil.test/pay","https://merch-prod.payu.com/pay","http://merch-prod.snd.payu.com/pay","https://merch-prod.snd.payu.com:444/pay","https://secure.snd.payu.com.evil.test/pay","https://secure.snd.payu.com:444/pay",
            "https://attacker@secure.snd.payu.com/pay","javascript:alert(1)")
        bad.forEach { assertThrows(IllegalArgumentException::class.java) { TopupStatus.parse(response("PENDING",it),pending) } }
        assertThrows(IllegalArgumentException::class.java) { TopupStatus.parse(response("COMPLETED",amount=1235uL),pending) }
        assertThrows(IllegalArgumentException::class.java) { TopupStatus.parse(response("COMPLETED",id=Bytes.of(ByteArray(32))),pending) }
        assertThrows(IllegalArgumentException::class.java) { TopupStatus.parse(response("COMPLETED","https://secure.snd.payu.com/pay"),pending) }
    }
}
