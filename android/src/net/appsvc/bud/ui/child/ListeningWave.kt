package net.appsvc.bud.ui.child

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.os.SystemClock
import android.view.View
import kotlin.math.sin

/** Standby is a slow status pulse. Only active capture reads the microphone level. */
internal class ListeningWave(
    context: Context,
    private val motion: Boolean,
    private val standby:Boolean = false,
    private val dark:Boolean = false,
    private val level: () -> Float
) : View(context), Runnable {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private val weights = floatArrayOf(.36f,.62f,.85f,1f,.85f,.62f,.36f)
    private var active = false

    private val interval=if(standby) 240L else 80L

    init {
        contentDescription = if(standby)"等待唤醒词" else "正在聆听"
        visibility = GONE
    }

    private fun syncVisibility() {
        removeCallbacks(this)
        active = motion && isAttachedToWindow && isShown && windowVisibility == VISIBLE &&
            hasWindowFocus() && context.allowsMotion()
        invalidate()
        if (active) postDelayed(this, interval)
    }

    override fun run() {
        if (!active || !isShown || !hasWindowFocus() || windowVisibility != VISIBLE) return
        invalidate()
        postDelayed(this, interval)
    }
    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        syncVisibility()
    }
    override fun onDetachedFromWindow() {
        active = false
        removeCallbacks(this)
        super.onDetachedFromWindow()
    }
    override fun onWindowFocusChanged(focus: Boolean) {
        super.onWindowFocusChanged(focus)
        syncVisibility()
    }
    override fun onWindowVisibilityChanged(v: Int) {
        super.onWindowVisibilityChanged(v)
        syncVisibility()
    }
    override fun onVisibilityChanged(view: View, visibility: Int) {
        super.onVisibilityChanged(view, visibility)
        if (isAttachedToWindow) syncVisibility()
    }

    override fun onDraw(canvas: Canvas) {
        val step = minOf(height * .31f, width / 9f)
        val period=if(standby)3840L else 1440L
        val phase = if (active) (SystemClock.uptimeMillis() % period) * (6.283185f / period) else 0f
        val volume = if (standby) .22f else if (motion) level().coerceIn(0f,1f) else .45f
        paint.strokeWidth = step * .53f
        val cy = height * .5f
        for (i in weights.indices) {
            val x = width*.5f + (i-3)*step
            val pulse = .5f + .5f * sin(phase - i*.82f)
            val h = cy * weights[i] * (.11f + pulse*.19f + volume*.48f)
            paint.color = if (i == 3) 0xffe79e39.toInt() else if(dark)0xff8fe5cc.toInt() else 0xff21846f.toInt()
            canvas.drawLine(x, cy-h, x, cy+h, paint)
        }
    }
}
