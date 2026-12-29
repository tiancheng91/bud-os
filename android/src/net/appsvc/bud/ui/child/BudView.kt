package net.appsvc.bud.ui.child

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.view.View
import net.appsvc.bud.R
import net.appsvc.bud.ui.child.BudMotion.Mood

internal fun Context.allowsMotion() =
    !getSystemService(PowerManager::class.java).isPowerSaveMode &&
        (Build.VERSION.SDK_INT < 26 || ValueAnimator.areAnimatorsEnabled())

/** One visible mascot, drawn without per-frame allocations or relayout. */
internal class BudView(
    context: Context,
    private val motion: Boolean,
    private val low: Boolean = false,
    livelyHome: Boolean = false,
    private val voice: () -> Float = { 0f }
) : View(context), Runnable {
    companion object { const val TAG = "bud-mascot" }

    private val pose = BudMotion(livelyHome = livelyHome && motion && !low)
    private var night: NightScene? = null
    private var enteredSleep = false
    private var active = false
    private var enabledMotion = false
    private var base = Mood.IDLE
    private var drowsy = false
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private val body = context.getDrawable(R.drawable.bud_body)!!.apply { setBounds(10, 115, 250, 260) }
    private val head = context.getDrawable(R.drawable.bud_head)!!.apply { setBounds(10, 20, 250, 200) }
    private val leaves = context.getDrawable(R.drawable.bud_sprout)!!.apply { setBounds(84, 4, 188, 56) }
    private val smile = Path().apply {
        moveTo(113f,145f)
        quadTo(131f,150f,148f,145f)
        cubicTo(146f,174f,113f,173f,113f,145f)
    }
    private val tongue = Path().apply {
        moveTo(119f,160f)
        quadTo(130f,151f,143f,160f)
        quadTo(131f,173f,119f,160f)
    }
    private val line = Path()
    init {
        tag = TAG
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun display(value: Mood) {
        if (base == value) return
        base = value
        if (value == Mood.SLEEP) night = NightScene()
        change()
    }

    fun doze(value: Boolean) {
        if (base == Mood.SLEEP || value == drowsy) return
        drowsy = value
        change()
    }

    fun greet(songChanged:Boolean=false) {
        if (!active || !enabledMotion) return
        val now=SystemClock.uptimeMillis()
        if(songChanged)pose.songChanged(now) else pose.tap(now)
        restart()
    }

    private fun change() {
        pose.enter(if (drowsy) Mood.DROWSY else base, SystemClock.uptimeMillis(), active && enabledMotion)
        restart()
    }

    private fun restart() {
        removeCallbacks(this)
        run()
    }

    override fun run() {
        if (!active || !isShown || !hasWindowFocus() || windowVisibility != VISIBLE) return
        val level = if (enabledMotion && pose.mood == Mood.TALK) voice() else 0f
        val delay = pose.step(SystemClock.uptimeMillis(), level, enabledMotion)
        invalidate()
        if (delay >= 0L) postDelayed(this, delay)
    }

    fun pauseMotion() {
        active = false
        removeCallbacks(this)
    }

    private fun syncVisibility() {
        if (!isAttachedToWindow || !isShown || !hasWindowFocus() || windowVisibility != VISIBLE) {
            pauseMotion()
        } else if (!active) {
            active = true
            enabledMotion = motion && context.allowsMotion()
            val animateOnEntry = (base == Mood.SLEEP && !enteredSleep) || base == Mood.LISTEN || base == Mood.TALK || base == Mood.THINK
            pose.enter(if (drowsy) Mood.DROWSY else base, SystemClock.uptimeMillis(), enabledMotion && animateOnEntry)
            if (base == Mood.SLEEP) enteredSleep = true
            restart()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        syncVisibility()
    }
    override fun onDetachedFromWindow() {
        pauseMotion()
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

    override fun onDraw(c: Canvas) {
        val sleeping = base == Mood.SLEEP
        val scale = if (sleeping) minOf(width/360f, height/304f) else minOf(width/268f, height/264f)
        c.save()
        c.translate((width-260*scale)/2f, (height-255*scale)/2f)
        c.scale(scale, scale)
        paint.style = Paint.Style.FILL
        paint.color = 0x3837773f
        c.drawOval(38f,225f,220f,247f,paint)
        if (sleeping) night?.sky(c)
        c.save()
        c.rotate(-6f,130f,135f)
        if (!sleeping) body.draw(c)
        c.translate(0f,pose.lift)
        c.rotate(pose.tilt,130f,150f)
        head.draw(c)
        c.save()
        if (low) c.scale(1f,.76f,128f,51f)
        c.rotate(if (low) 28f else pose.leaf,128f,51f)
        leaves.draw(c)
        c.restore()
        paint.color = 0xffff8960.toInt()
        c.drawOval(70f,143f,96f,159f,paint)
        c.drawOval(165f,143f,191f,159f,paint)
        eye(c,98f + pose.glance, -pose.wink)
        eye(c,163f + pose.glance, pose.wink)
        paint.color = 0xff282e32.toInt()
        if (sleeping && pose.yawn > .12f) {
            val h = 3f + 8f * pose.yawn
            c.drawOval(124f,151f-h,137f,151f+h,paint)
        } else if (pose.mouth < .28f) {
            arc(c,130.5f,148f,12f,9f,4f)
        } else {
            c.save()
            c.scale(.75f+.25f*pose.mouth,pose.mouth,130f,147f)
            c.drawPath(smile,paint)
            paint.color = 0xffff7970.toInt()
            c.drawPath(tongue,paint)
            c.restore()
        }
        c.restore()
        if (sleeping) night?.blanket(c, pose.tuck, pose.breath)
        if (low) {
            // A tilted battery sticker above the left ear. No animation clock.
            c.save()
            c.rotate(-14f,43f,35f)
            paint.style = Paint.Style.FILL
            paint.color = 0xfffff6dc.toInt()
            c.drawRoundRect(9f,13f,79f,56f,12f,12f,paint)
            paint.color = 0xff653c39.toInt()
            c.drawRoundRect(14f,18f,66f,51f,8f,8f,paint)
            c.drawRoundRect(63f,27f,74f,42f,4f,4f,paint)
            paint.color = 0xfffff6dc.toInt()
            c.drawRoundRect(18f,22f,62f,47f,5f,5f,paint)
            paint.color = 0xffef623c.toInt()
            c.drawRoundRect(21f,25f,31f,44f,3f,3f,paint)
            c.drawLine(44f,28f,44f,35f,paint.apply { strokeWidth = 4f })
            c.drawCircle(44f,41f,2.2f,paint)
            c.restore()
        }
        c.restore()
    }

    private fun eye(c: Canvas, x: Float, wink: Float) {
        paint.color = 0xff282e32.toInt()
        val open = 1f - maxOf(pose.closed, wink)
        if (open < .23f) {
            arc(c,x,133f,9f,if (pose.mood == Mood.DROWSY || pose.mood == Mood.SLEEP) 9f else -10f,4f)
        } else {
            val half = 12f * open * pose.eyes
            c.drawOval(x-8,132-half,x+8,132+half,paint)
            paint.color = 0xffffffff.toInt()
            c.drawCircle(x+2,132-5*open,3*open,paint)
        }
    }

    private fun arc(c: Canvas, x: Float, y: Float, r: Float, bend: Float, stroke: Float) {
        line.rewind()
        line.moveTo(x-r,y)
        line.quadTo(x,y+bend,x+r,y)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = stroke
        c.drawPath(line,paint)
        paint.style = Paint.Style.FILL
    }
}
