package pl.cherryjuice.otc.transport

import java.io.ByteArrayOutputStream
import java.io.InputStream

internal fun InputStream.readBounded(max:Int):ByteArray {
    require(max in 1..1024*1024)
    val out=ByteArrayOutputStream(minOf(max,8192))
    val buf=ByteArray(8192)
    while(true) {
        val n=read(buf)
        if(n<0) return out.toByteArray()
        if(n==0) continue
        require(n<=max-out.size()) { "Payload exceeds local limit" }
        out.write(buf,0,n)
    }
}
