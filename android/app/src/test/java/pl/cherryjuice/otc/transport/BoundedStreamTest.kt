package pl.cherryjuice.otc.transport

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream

class BoundedStreamTest {
    @Test fun exactLimit() {
        val data=ByteArray(8192){7}
        assertArrayEquals(data,ByteArrayInputStream(data).readBounded(data.size))
    }
    @Test(expected=IllegalArgumentException::class) fun overLimitRejected() {
        ByteArrayInputStream(ByteArray(8193)).readBounded(8192)
    }
}
