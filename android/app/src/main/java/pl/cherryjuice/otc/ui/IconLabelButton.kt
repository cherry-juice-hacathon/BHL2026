package pl.cherryjuice.otc.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.view.Gravity
import android.view.View
import android.widget.Button
import kotlin.math.ceil

/**
 * Native Button semantics (focus, enabled/pressed state, click, accessibility and text)
 * with an explicitly measured icon/label block. No compound drawable placement,
 * post-layout padding mutation or character-count width approximation.
 */
internal class IconLabelButton(context:Context):Button(context) {
    private var contentIcon:Drawable?=null
    private var iconPosition=IconPosition.START
    private var iconGap=0
    private var measuredContent:MeasuredContent?=null

    fun setContentIcon(icon:Drawable?,position:IconPosition,gapPx:Int) {
        contentIcon?.callback=null
        contentIcon=icon
        iconPosition=position
        iconGap=gapPx.coerceAtLeast(0)
        icon?.callback=this
        icon?.state=drawableState
        measuredContent=null
        requestLayout()
        invalidate()
    }

    private data class MeasuredContent(val layout:StaticLayout?,val bounds:IconContentBounds)

    private fun iconSize():ContentSize {
        val d=contentIcon?:return ContentSize(0,0)
        return ContentSize(d.bounds.width().coerceAtLeast(0),d.bounds.height().coerceAtLeast(0))
    }
    private fun labelText():CharSequence = if(iconPosition==IconPosition.ONLY)"" else text.orEmpty()
    private fun startAligned():Boolean = (Gravity.getAbsoluteGravity(gravity,layoutDirection) and Gravity.HORIZONTAL_GRAVITY_MASK)!=Gravity.CENTER_HORIZONTAL
    private fun labelPaint()=TextPaint(paint).apply{
        color=currentTextColor
        drawableState=this@IconLabelButton.drawableState
    }
    private fun desiredLabelWidth(label:CharSequence):Int =
        if(label.isEmpty())0 else ceil(Layout.getDesiredWidth(label,labelPaint()).toDouble()).toInt().coerceAtLeast(1)

    private fun measureContent(availableWidth:Int):MeasuredContent {
        val glyph=iconSize()
        val label=labelText()
        val horizontal=iconPosition==IconPosition.START||iconPosition==IconPosition.END
        val occupied=if(horizontal)glyph.width+(if(label.isNotEmpty())iconGap else 0) else 0
        val widthBudget=(availableWidth-occupied).coerceAtLeast(1)
        val labelWidth=minOf(desiredLabelWidth(label),widthBudget)
        val layout=if(labelWidth==0)null else StaticLayout.Builder.obtain(label,0,label.length,labelPaint(),labelWidth)
            .setAlignment(if(startAligned())Layout.Alignment.ALIGN_NORMAL else Layout.Alignment.ALIGN_CENTER)
            .setIncludePad(includeFontPadding)
            .setLineSpacing(lineSpacingExtra,lineSpacingMultiplier)
            .setBreakStrategy(breakStrategy)
            .setHyphenationFrequency(hyphenationFrequency)
            .build()
        val labelSize=if(layout==null)ContentSize(0,0) else ContentSize(layout.width,layout.height)
        return MeasuredContent(layout,iconContentBounds(glyph,labelSize,iconGap,iconPosition,layoutDirection==View.LAYOUT_DIRECTION_RTL))
    }

    override fun onMeasure(widthMeasureSpec:Int,heightMeasureSpec:Int) {
        if(contentIcon==null){measuredContent=null;super.onMeasure(widthMeasureSpec,heightMeasureSpec);return}
        val glyph=iconSize()
        val label=labelText()
        val natural=desiredLabelWidth(label)
        val naturalWidth=when(iconPosition){
            IconPosition.ONLY->glyph.width
            IconPosition.ABOVE->maxOf(glyph.width,natural)
            else->glyph.width+natural+if(label.isNotEmpty())iconGap else 0
        }
        val wantedWidth=maxOf(suggestedMinimumWidth,minWidth,naturalWidth+paddingLeft+paddingRight)
        val width=resolveSize(wantedWidth,widthMeasureSpec)
        val content=measureContent((width-paddingLeft-paddingRight).coerceAtLeast(0))
        val wantedHeight=maxOf(suggestedMinimumHeight,minHeight,content.bounds.size.height+paddingTop+paddingBottom)
        val height=resolveSize(wantedHeight,heightMeasureSpec)
        // Keep TextView's native internal layout available for accessibility and focus.
        super.onMeasure(MeasureSpec.makeMeasureSpec(width,MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(height,MeasureSpec.EXACTLY))
        measuredContent=content
        setMeasuredDimension(width,height)
    }

    override fun onDraw(canvas:Canvas) {
        val glyph=contentIcon
        if(glyph==null){super.onDraw(canvas);return}
        val available=ContentSize((width-paddingLeft-paddingRight).coerceAtLeast(0),(height-paddingTop-paddingBottom).coerceAtLeast(0))
        val content=measuredContent?:measureContent(available.width)
        val origin=contentOrigin(available,content.bounds.size,startAligned(),layoutDirection==View.LAYOUT_DIRECTION_RTL)
        val x=paddingLeft+origin.x
        val y=paddingTop+origin.y
        val save=canvas.save()
        canvas.translate((x+content.bounds.icon.x).toFloat(),(y+content.bounds.icon.y).toFloat())
        glyph.draw(canvas)
        canvas.restoreToCount(save)
        content.layout?.let{layout->
            // Preserve state-list colors even when no new measure is required.
            layout.paint.color=currentTextColor
            layout.paint.drawableState=drawableState
            val labelSave=canvas.save()
            canvas.translate((x+content.bounds.label.x).toFloat(),(y+content.bounds.label.y).toFloat())
            layout.draw(canvas)
            canvas.restoreToCount(labelSave)
        }
    }

    override fun onTextChanged(text:CharSequence?,start:Int,lengthBefore:Int,lengthAfter:Int){
        super.onTextChanged(text,start,lengthBefore,lengthAfter)
        measuredContent=null
        if(contentIcon!=null)requestLayout()
    }

    override fun drawableStateChanged(){
        super.drawableStateChanged()
        contentIcon?.state=drawableState
        invalidate()
    }
    override fun verifyDrawable(who:Drawable):Boolean=who===contentIcon||super.verifyDrawable(who)
}
