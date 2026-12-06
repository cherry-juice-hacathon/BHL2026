package pl.cherryjuice.otc.ui

internal enum class IconPosition { START, END, ABOVE, ONLY }
internal data class ContentSize(val width:Int,val height:Int)
internal data class ContentPoint(val x:Int,val y:Int)
internal data class IconContentBounds(val size:ContentSize,val icon:ContentPoint,val label:ContentPoint)

/** Positions are local to the measured content block, independent of the enclosing button. */
internal fun iconContentBounds(icon:ContentSize,label:ContentSize,gap:Int,position:IconPosition,rtl:Boolean=false):IconContentBounds {
    val spacing=if(label.width==0||label.height==0||icon.width==0||icon.height==0||position==IconPosition.ONLY)0 else gap
    return when(position) {
        IconPosition.ONLY->IconContentBounds(icon,ContentPoint(0,0),ContentPoint(0,0))
        IconPosition.ABOVE->{
            val w=maxOf(icon.width,label.width)
            IconContentBounds(ContentSize(w,icon.height+spacing+label.height),
                ContentPoint((w-icon.width)/2,0),ContentPoint((w-label.width)/2,icon.height+spacing))
        }
        IconPosition.START,IconPosition.END->{
            val h=maxOf(icon.height,label.height)
            val first=(position==IconPosition.START)!=rtl
            IconContentBounds(ContentSize(icon.width+spacing+label.width,h),
                ContentPoint(if(first)0 else label.width+spacing,(h-icon.height)/2),
                ContentPoint(if(first)icon.width+spacing else 0,(h-label.height)/2))
        }
    }
}

internal fun contentOrigin(available:ContentSize,content:ContentSize,startAligned:Boolean=false,rtl:Boolean=false):ContentPoint {
    val x=if(startAligned) {if(rtl)available.width-content.width else 0} else (available.width-content.width)/2
    return ContentPoint(x.coerceAtLeast(0),((available.height-content.height)/2).coerceAtLeast(0))
}
