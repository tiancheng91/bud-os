package net.appsvc.bud.ui.child

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.RectF
import android.os.SystemClock
import android.view.View
import net.appsvc.bud.Session
import kotlin.math.sin

/** A small, dim light on black. It reads levels already available to the UI.
 * No second recorder, screen lock or per-frame layout. */
internal class QuietOrb(context: Context, private val session: Session, reveal: () -> Unit) : View(context) {
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val bounds = RectF()
    private companion object {
        // Decoded once on first use of A. The default B never opens the asset.
        var cachedOrb: Bitmap? = null
    }
    private val orb = if (session.prefs.getBoolean("quietOrb", false)) {
        cachedOrb ?: context.assets.open("orb.png").use { BitmapFactory.decodeStream(it) }
            .also { cachedOrb = it }
    } else null
    private var idleSince = SystemClock.uptimeMillis()
    private val muted = session.prefs.getBoolean("reduceMotion",false) ||
        session.prefs.getString("powerMode","normal")=="eco"
    private var motion = false
    private var level = 0f
    private var state = ""
    private val colors = intArrayOf(0xff3aa8bd.toInt(), 0xff4ce2b8.toInt(), 0xffacf1e1.toInt(),
        0xff82b7ff.toInt(), 0xff9c84ed.toInt())

    private fun drawIndicator(canvas: Canvas, t: Float, active: Boolean, waiting: Boolean) {
        val scale = minOf(minOf(width, height) / 480f, resources.displayMetrics.density * 1.2f)
        val cx = width * .5f
        val cy = height * .5f
        val pulse = sin(1.256637f * t)
        val energy = when {
            active -> .25f + level * .75f
            waiting -> .26f + .14f * sin(5f*t)
            else -> 0f
        }
        if (orb != null) {
            val r = scale * 96f * (.83f + .056f*pulse + .24f*energy)
            bounds.set(cx-r, cy-r, cx+r, cy+r)
            ink.alpha = (255f * (.76f + .09f*pulse + .26f*energy)).toInt().coerceIn(0,255)
            canvas.drawBitmap(orb, null, bounds, ink)
        } else {
            val radius = 6f * scale
            for (i in 0..4) {
                val k = i-2
                val x = cx + k*22f*scale
                val y = cy + scale * when {
                    !motion -> 0f
                    waiting -> 5f*sin(6f*t - i*1.2f)
                    active -> 0f
                    else -> sin(1.256637f*t - i*.6f)
                }
                val variation = if (motion && active) 15f*sin(t*8f+i*1.5f) else 0f
                val half = radius + scale*energy*(1f-kotlin.math.abs(k)*.26f)*(51f+variation)*.5f
                ink.color = colors[i]
                ink.alpha = (255f*(.81f+.08f*pulse+.16f*energy)).toInt().coerceIn(0,255)
                canvas.drawRoundRect(x-radius,y-half,x+radius,y+half,radius,radius,ink)
            }
        }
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
            idleSince = SystemClock.uptimeMillis()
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
        val target = when {
            !motion -> if (active) .35f else 0f
            session.capturing -> session.micLevel
            session.speaking -> session.speechLevel
            else -> 0f
        }
        level = if (!motion) target else level*.73f + target.coerceIn(0f,1f)*.27f
        val now = SystemClock.uptimeMillis()
        val t = if (motion) (now%60000L)*.001f else 0f
        drawIndicator(canvas, t, active, waiting)
        removeCallbacks(tick)
        val busy = active || waiting
        if (motion && isShown && hasWindowFocus() && (busy || now-idleSince < 30000L)) {
            postDelayed(tick, if (busy) 84L else 250L)
        }
    }
}
