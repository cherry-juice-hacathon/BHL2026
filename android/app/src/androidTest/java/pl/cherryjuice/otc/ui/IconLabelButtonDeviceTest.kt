package pl.cherryjuice.otc.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.View
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class IconLabelButtonDeviceTest {
    @Test fun iconOnlyDrawsInTheActualCenter() {
        val instrumentation=InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val button=IconLabelButton(instrumentation.targetContext).apply{
                background=ColorDrawable(Color.TRANSPARENT)
                setPadding(0,0,0,0);gravity=Gravity.CENTER;text=""
                minWidth=0;minimumWidth=0;minHeight=0;minimumHeight=0
                setContentIcon(ColorDrawable(Color.GREEN).apply{setBounds(0,0,24,24)},IconPosition.ONLY,0)
            }
            button.measure(View.MeasureSpec.makeMeasureSpec(96,View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(96,View.MeasureSpec.EXACTLY))
            button.layout(0,0,96,96)
            val bitmap=Bitmap.createBitmap(96,96,Bitmap.Config.ARGB_8888)
            button.draw(Canvas(bitmap))
            for(y in 0 until 96)for(x in 0 until 96) {
                val expected=x in 36 until 60&&y in 36 until 60
                assertEquals("pixel ($x,$y)",expected,bitmap.getPixel(x,y)==Color.GREEN)
            }
            bitmap.recycle()
        }
    }
}
