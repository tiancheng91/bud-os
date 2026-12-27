package net.appsvc.bud.ui.child

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.os.SystemClock
import android.view.View
import net.appsvc.bud.Session
import kotlin.math.sin

/** A small, dim light on black. It reads levels already available to the UI.
 * No second recorder, screen lock, bitmap cache or per-frame layout. */
internal class QuietOrb(context: Context, private val session: Session, reveal: () -> Unit) : View(context) {
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private val line = Path()
    private val halo = RadialGradient(0f,0f,1.45f,
        intArrayOf(0xff43779e.toInt(),0xff222650.toInt(),0x00111228),
        floatArrayOf(0f,.48f,1f), Shader.TileMode.CLAMP)
    private val current = LinearGradient(-1f,0f,1f,0f,
        intArrayOf(0xff3492c8.toInt(),0xff65dfc6.toInt(),0xffb3eaf5.toInt(),
            0xff9f9ce9.toInt(),0xff7561bd.toInt()),null,Shader.TileMode.CLAMP)
    private val muted = session.prefs.getBoolean("reduceMotion",false) ||
        session.prefs.getString("powerMode","normal")=="eco"
    private var motion = false
    private var level = 0f
    private var state = ""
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
        val target = when {
            !motion -> if (active) .35f else 0f
            session.capturing -> session.micLevel
            session.speaking -> session.speechLevel
            else -> 0f
        }
        level = if (!motion) target else level*.73f + target.coerceIn(0f,1f)*.27f
        val t = if (motion) (SystemClock.uptimeMillis()%60000L)*.001f else 0f
        val breath = sin(t*1.0471976f)
        val size = minOf(width*.112f,height*.112f,resources.displayMetrics.density*40f)
        if (size <= 0) return
        val r = size * (1f + .034f*breath + .075f*level)
        val light = when {
            active -> .74f+.20f*level
            waiting -> .60f
            else -> .36f+.05f*breath
        }
        val amplitude = when {
            active -> .22f+.35f*level
            waiting -> .17f
            else -> .085f+.02f*breath
        }
        val phase = t * (if (active) 3.1415927f else if (waiting) 2.0943952f else 1.0471976f)
        canvas.save()
        canvas.translate(width*.5f,height*.5f)
        canvas.scale(r,r)
        ink.style=Paint.Style.FILL
        ink.shader=halo
        ink.alpha=(light*125).toInt()
        canvas.drawCircle(0f,0f,1.45f,ink)
        ink.style=Paint.Style.STROKE
        ink.shader=current
        for (i in 0..4) {
            line.rewind()
            for (j in 0..48) {
                val x=j/24f-1f
                val taper=1f-x*x
                val y=amplitude*taper*(.78f*sin(x*4.2f+phase+i*1.22f)+
                    .27f*sin(x*2.4f-phase+i*.56f))
                if (j==0) line.moveTo(x,y) else line.lineTo(x,y)
            }
            ink.strokeWidth=.116f
            ink.alpha=(light*17).toInt()
            canvas.drawPath(line,ink)
            ink.strokeWidth=maxOf(.027f,1.2f/r)
            ink.alpha=((if(i==2) 238 else 148)*light).toInt()
            canvas.drawPath(line,ink)
        }
        canvas.restore()
        removeCallbacks(tick)
        if (motion && isShown && hasWindowFocus()) postDelayed(tick,if(active) 50L else 100L)
    }
}
