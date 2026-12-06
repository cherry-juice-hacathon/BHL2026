package pl.cherryjuice.otc.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.min

/** Pure presentation of an active Nearby discovery, not a measurement of peer distance. */
internal class DiscoveryRadarView(context:Context,private val accent:Int):View(context) {
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG)
    private val density=resources.displayMetrics.density
    private var phase=0f
    private var scanning=true
    private var pulse:ValueAnimator?=null
    init {importantForAccessibility=IMPORTANT_FOR_ACCESSIBILITY_NO}
    fun setScanning(value:Boolean){scanning=value;updateAnimation();invalidate()}
    private fun updateAnimation(){
        val animate=scanning&&isAttachedToWindow&&windowVisibility==VISIBLE&&ValueAnimator.areAnimatorsEnabled()
        if(!animate){pulse?.cancel();pulse=null;return}
        if(pulse!=null)return
        pulse=ValueAnimator.ofFloat(0f,1f).apply {
            duration=2400L;repeatCount=ValueAnimator.INFINITE;interpolator=LinearInterpolator()
            addUpdateListener{phase=it.animatedValue as Float;invalidate()}
            start()
        }
    }
    override fun onAttachedToWindow(){super.onAttachedToWindow();updateAnimation()}
    override fun onWindowVisibilityChanged(visibility:Int){super.onWindowVisibilityChanged(visibility);updateAnimation()}
    override fun onDetachedFromWindow(){pulse?.cancel();pulse=null;super.onDetachedFromWindow()}
    override fun onDraw(canvas:Canvas){
        super.onDraw(canvas)
        val cx=width/2f;val cy=height/2f
        val maxR=min(width,height)*.46f
        if(maxR<=0)return
        val inner=min(35*density,maxR*.37f)
        paint.color=accent;paint.style=Paint.Style.STROKE;paint.strokeWidth=1.5f*density
        for(i in 0..2){
            val p=(phase+i/3f)%1f
            paint.alpha=if(scanning)(150*(1f-p)).toInt() else 70
            canvas.drawCircle(cx,cy,inner+(maxR-inner)*p,paint)
        }
        paint.alpha=25;paint.style=Paint.Style.FILL
        canvas.drawCircle(cx,cy,inner,paint)
        paint.alpha=255;paint.style=Paint.Style.STROKE;paint.strokeWidth=2.3f*density
        paint.strokeCap=Paint.Cap.ROUND;paint.strokeJoin=Paint.Join.ROUND
        val w=inner*.72f;val h=inner*1.22f
        canvas.drawRoundRect(RectF(cx-w/2,cy-h/2,cx+w/2,cy+h/2),5*density,5*density,paint)
        canvas.drawLine(cx-w*.18f,cy+h*.32f,cx+w*.18f,cy+h*.32f,paint)
    }
}
