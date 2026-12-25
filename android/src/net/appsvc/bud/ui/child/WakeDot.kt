package net.appsvc.bud.ui.child

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.os.SystemClock
import android.view.View
import kotlin.math.cos

/** Redraw only this dot while the launcher is visible. No microphone polling. */
internal class WakeDot(context: Context, private val ready: Boolean, private val motion: Boolean) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = if (ready) 0xff19865e.toInt() else 0xff869692.toInt()
    }
    override fun onDraw(canvas: Canvas) {
        val x = width*.5f
        val y = height*.5f
        val r = minOf(x,y)
        val pulse = ready && motion && isShown && windowVisibility == VISIBLE
        if (ready) {
            val phase = if(pulse) .5f-.5f*cos((SystemClock.uptimeMillis()%2600)*.00241661f) else .5f
            paint.alpha = 42
            canvas.drawCircle(x,y,r*(.57f+.41f*phase),paint)
        }
        paint.alpha = 255
        canvas.drawCircle(x,y,r*.43f,paint)
        if(pulse)postInvalidateDelayed(125L)
    }
}
