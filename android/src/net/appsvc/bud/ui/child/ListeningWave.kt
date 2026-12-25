package net.appsvc.bud.ui.child

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.os.SystemClock
import android.view.View
import kotlin.math.sin

/** Only visible during a real capture window. Poll one scalar instead of
 * posting every 20 ms microphone frame to the main thread. */
internal class ListeningWave(context: Context, private val motion: Boolean,
                             private val level: () -> Float) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private val weights = floatArrayOf(.36f,.62f,.85f,1f,.85f,.62f,.36f)
    init {
        contentDescription = "正在聆听"
        visibility = GONE
    }

    override fun onDraw(canvas: Canvas) {
        val step = minOf(height * .33f, width / 9f)
        val phase = if (motion) (SystemClock.uptimeMillis() % 1440) * .0043633f else 0f
        val volume = if (motion) level().coerceIn(0f,1f) else .45f
        paint.strokeWidth = step * .53f
        val cy = height * .5f
        for (i in weights.indices) {
            val x = width*.5f + (i-3)*step
            val pulse = .5f + .5f * sin(phase - i*.82f)
            val h = cy * weights[i] * (.11f + pulse*.19f + volume*.48f)
            paint.color = if (i == 3) 0xffe79e39.toInt() else 0xff21846f.toInt()
            canvas.drawLine(x, cy-h, x, cy+h, paint)
        }
        if (motion && isShown && windowVisibility == VISIBLE) postInvalidateDelayed(80)
    }
}
