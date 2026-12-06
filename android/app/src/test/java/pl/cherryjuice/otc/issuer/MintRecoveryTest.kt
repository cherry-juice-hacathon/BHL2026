package pl.cherryjuice.otc.issuer

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class MintRecoveryTest {
    @Test fun validRetryReusesExactRequest() = runBlocking {
        val original=byteArrayOf(1,2,3)
        val (request,result)=submitMintWithRecovery(original,
            fresh={error("unexpected fresh request")},discard={error("unexpected discard")},
            submit={assertSame(original,it);42})
        assertSame(original,request)
        assertEquals(42,result)
    }

    @Test fun expiredRetryCreatesOneFreshRequest() = runBlocking {
        val original=byteArrayOf(1)
        val replacement=byteArrayOf(2)
        val calls=mutableListOf<ByteArray>()
        var discarded=false
        val (request,result)=submitMintWithRecovery(original,
            fresh={assertTrue(discarded);replacement},discard={discarded=true},
            submit={calls.add(it);if(it===original)throw IssuerHttpException(410);42})
        assertEquals(2,calls.size)
        assertSame(original,calls[0])
        assertSame(replacement,calls[1])
        assertSame(replacement,request)
        assertEquals(42,result)
    }

    @Test fun genericFailurePreservesPendingRequest() = runBlocking {
        try {
            submitMintWithRecovery("original",fresh={error("unexpected fresh request")},
                discard={error("unexpected discard")},submit={throw IssuerHttpException(400)})
            fail("expected HTTP error")
        } catch(e:IssuerHttpException) { assertEquals(400,e.status) }
    }

    @Test fun secondExpiryDoesNotLoop() = runBlocking {
        var created=0
        var discarded=0
        try {
            submitMintWithRecovery("original",fresh={created++;"replacement"},
                discard={discarded++},submit={throw IssuerHttpException(410)})
            fail("expected bounded recovery failure")
        } catch(e:IllegalStateException) {
            assertEquals(1,created)
            assertEquals(1,discarded)
            assertTrue(e.message!!.contains("wygasło"))
        }
    }
}
