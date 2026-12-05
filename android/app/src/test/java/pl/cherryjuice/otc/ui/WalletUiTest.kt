package pl.cherryjuice.otc.ui

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.pow

class WalletUiTest {
    @Test fun amountParsesPolishAndEnglishSeparatorsExactly() {
        assertEquals(3005uL,WalletActivity.parseAmount("30,05"))
        assertEquals(3005uL,WalletActivity.parseAmount("30.05"))
        assertEquals(3010uL,WalletActivity.parseAmount("30,1"))
        assertEquals(1uL,WalletActivity.parseAmount("0,01"))
        listOf("0","-1","1,234","1e3","1,2.3","").forEach { raw ->
            assertTrue(runCatching{WalletActivity.parseAmount(raw)}.isFailure)
        }
    }

    private fun luminance(rgb:Int):Double {
        fun channel(shift:Int):Double {
            val v=((rgb shr shift) and 255)/255.0
            return if(v<=0.04045)v/12.92 else ((v+0.055)/1.055).pow(2.4)
        }
        return 0.2126*channel(16)+0.7152*channel(8)+0.0722*channel(0)
    }
    @Test fun designTextPairsMeetWcagAaContrast() {
        val pairs=listOf(0xFFFFFF to 0x354EDB,0x121B32 to 0xF1F4FA,
            0xD3DFFF to 0x223159,0x087D61 to 0xFFFFFF,0xA35B10 to 0xFFFFFF,
            0xD3DFFF to 0x263B85,0x475569 to 0xF1F4FA,0xFFCA7F to 0x223159)
        pairs.forEach { (fg,bg) ->
            val a=luminance(fg);val b=luminance(bg)
            assertTrue("Contrast for ${fg.toString(16)} / ${bg.toString(16)}",
                (maxOf(a,b)+0.05)/(minOf(a,b)+0.05)>=4.5)
        }
    }
}
