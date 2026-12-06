package pl.cherryjuice.otc.ui

import org.junit.Assert.*
import org.junit.Test

class IconContentLayoutTest {
    @Test fun horizontalGroupIsCenteredAndVerticallyAligned() {
        val b=iconContentBounds(ContentSize(24,24),ContentSize(132,20),8,IconPosition.START)
        assertEquals(ContentSize(164,24),b.size)
        assertEquals(ContentPoint(0,0),b.icon)
        assertEquals(ContentPoint(32,2),b.label)
        assertEquals(ContentPoint(58,16),contentOrigin(ContentSize(280,56),b.size))
    }
    @Test fun stackedPaymentAndNavigationIconsShareTextCenter() {
        val b=iconContentBounds(ContentSize(24,24),ContentSize(94,20),6,IconPosition.ABOVE)
        assertEquals(ContentSize(94,50),b.size)
        assertEquals(ContentPoint(35,0),b.icon)
        assertEquals(ContentPoint(0,30),b.label)
        assertEquals(ContentPoint(33,20),contentOrigin(ContentSize(160,90),b.size))
    }
    @Test fun multilineLabelDoesNotMoveIconToFirstLine() {
        val b=iconContentBounds(ContentSize(26,26),ContentSize(140,46),16,IconPosition.START)
        assertEquals(ContentPoint(0,10),b.icon)
        assertEquals(ContentPoint(42,0),b.label)
        assertEquals(ContentPoint(0,7),contentOrigin(ContentSize(280,60),b.size,startAligned=true))
    }
    @Test fun trailingIconAndRtlRespectLogicalPosition() {
        val i=ContentSize(22,22);val t=ContentSize(100,20)
        val end=iconContentBounds(i,t,8,IconPosition.END)
        assertEquals(ContentPoint(108,0),end.icon)
        assertEquals(ContentPoint(0,1),end.label)
        assertEquals(end.icon,iconContentBounds(i,t,8,IconPosition.START,rtl=true).icon)
    }
    @Test fun iconOnlyButtonHasNoInvisibleTextLine() {
        val b=iconContentBounds(ContentSize(24,24),ContentSize(0,0),8,IconPosition.ONLY)
        assertEquals(ContentSize(24,24),b.size)
        assertEquals(ContentPoint(12,12),contentOrigin(ContentSize(48,48),b.size))
    }
}
