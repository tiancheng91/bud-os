package net.appsvc.bud.ui.child

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.os.SystemClock
import android.view.View
import net.appsvc.bud.Session
import kotlin.math.sin

/** A small, dim light on black. It reads levels already available to the UI.
 * No second recorder, screen lock, bitmap cache or per-frame layout. */
internal class QuietOrb(context: Context, private val session: Session, reveal: () -> Unit) : View(context) {
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private val line = Path()
    private var emphasis = 0f
    private val muted = session.prefs.getBoolean("reduceMotion",false) ||
        session.prefs.getString("powerMode","normal")=="eco"
    private var motion = false
    private var level = 0f
    private var state = ""
    // D10 draws in physical pixels. Keep a readable waveform even with motion disabled.
    private val colors = intArrayOf(0xff48bded.toInt(), 0xff58dfc6.toInt(), 0xffadf7f4.toInt(),
        0xff9db5ff.toInt(), 0xffb18af3.toInt())

    private fun drawD10(canvas: Canvas, t: Float, active: Boolean, waiting: Boolean) {
        val w = minOf(width, height) * .145f
        if (w <= 0f) return
        val cx = width * .5f
        val cy = height * .5f
        val phase = t * (if (active) 3.14f else if (waiting) 2.1f else 1.57f)
        val pulse = sin(phase)
        val amplitude = w * (.23f + .045f * pulse + .11f * emphasis + .31f * level)
        ink.shader = null
        ink.style = Paint.Style.FILL
        ink.color = 0xff132344.toInt()
        for (i in 5 downTo 1) {
            ink.alpha = 42
            canvas.drawCircle(cx, cy, w * (.27f + i * .17f + .04f * pulse), ink)
        }
        ink.style = Paint.Style.STROKE
        for (i in 0..4) {
            line.rewind()
            for (j in 0..40) {
                val x = j / 20f - 1f
                val y = amplitude * (1f - x*x) * sin(x*4.2f + phase + i*1.22f)
                if (j == 0) line.moveTo(cx - w, cy) else line.lineTo(cx + w*x, cy + y)
            }
            ink.color = colors[i]
            ink.alpha = if (i == 2) 235 else 175
            ink.strokeWidth = maxOf(2f, w * (if (i == 2) .048f else .033f))
            canvas.drawPath(line, ink)
        }
        removeCallbacks(tick)
        if (motion && isShown && hasWindowFocus()) postDelayed(tick, if (active) 50L else 125L)
    }

    private val tick = Runnable { invalidate() }

    init {
        setBackgroundColor(Color.BLACK)
        // Touch is handled by Home. Accessibility users can perform the same action.
        setOnClickListener { reveal() }
        update()
    }

    fun update() {
        val next = when {
            session.capturing -> "正在聆听"
            session.thinking -> "正在思考"
            session.speaking -> "正在说话"
            session.playing -> "正在播放"
            session.listening -> "等待唤醒词"
            else -> "麦克风已关闭"
        }
        if (next != state) {
            state = next
            contentDescription = "黑屏听音，$next，双击打开桌面"
            invalidate()
        }
    }
    private fun sync() {
        removeCallbacks(tick)
        motion = !muted && isAttachedToWindow && windowVisibility == VISIBLE &&
            hasWindowFocus() && context.allowsMotion()
        invalidate()
    }
    override fun onAttachedToWindow() { super.onAttachedToWindow(); sync() }
    override fun onDetachedFromWindow() {
        motion=false
        removeCallbacks(tick)
        super.onDetachedFromWindow()
    }
    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (isAttachedToWindow) sync()
    }
    override fun onWindowFocusChanged(focus: Boolean) { super.onWindowFocusChanged(focus); sync() }

    override fun onDraw(canvas: Canvas) {
        val active = session.capturing || session.speaking
        val waiting = session.thinking
        val step = if (motion) .36f else 1f
        emphasis += ((if (active || waiting) 1f else 0f) - emphasis) * step
        val target = when {
            !motion -> if (active) .35f else 0f
            session.capturing -> session.micLevel
            session.speaking -> session.speechLevel
            else -> 0f
        }
        level = if (!motion) target else level*.73f + target.coerceIn(0f,1f)*.27f
        val t = if (motion) (SystemClock.uptimeMillis()%60000L)*.001f else 0f
        drawD10(canvas, t, active, waiting)
    }
}
