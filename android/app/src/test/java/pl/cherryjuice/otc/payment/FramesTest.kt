package pl.cherryjuice.otc.payment

import org.junit.Assert.*
import org.junit.Test
import pl.cherryjuice.otc.protocol.*

class FramesTest {
    @Test fun exactFrameRoundtrip() {
        val raw=Frames.encode(Message.ACK,bytes(ByteArray(32)),bytes(ByteArray(32)),bytes(ByteArray(72)))
        val f=Frames.decode(raw,256*1024)
        assertEquals(Message.ACK,f.type)
        assertEquals(3,f.fields.size)
    }
    @Test(expected=IllegalArgumentException::class) fun overLimitControl() {
        Frames.encode(Message.ERROR,bytes(ByteArray(16*1024)))
    }
    @Test(expected=IllegalArgumentException::class) fun wrongFieldCount() {
        Frames.encode(Message.RESUME,bytes(ByteArray(32)))
    }
    @Test(expected=IllegalArgumentException::class) fun overLimitData() {
        val raw=Frames.encode(Message.TRUST,bytes(ByteArray(20000)))
        Frames.decode(raw,16000)
    }
}
