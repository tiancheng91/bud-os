package net.appsvc.bud.ui.child

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path

/** Same design coordinates as BudView. All paths are built once, on the sleep page only. */
internal class NightScene {
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private val moon = Path().apply {
        moveTo(12f, 6f)
        cubicTo(-31f, 2f, -34f, 65f, 11f, 64f)
        quadTo(29f, 63f, 36f, 46f)
        cubicTo(5f, 50f, -2f, 23f, 12f, 6f)
    }
    private val star = Path().apply {
        moveTo(0f,-10f)
        quadTo(1f,-2f,8f,0f)
        quadTo(1f,2f,0f,10f)
        quadTo(-1f,2f,-8f,0f)
        quadTo(-1f,-2f,0f,-10f)
    }
    private val pillow = Path().apply {
        moveTo(5f,113f)
        cubicTo(-24f,90f,-38f,128f,-20f,148f)
        quadTo(-27f,240f,43f,249f)
        quadTo(143f,275f,250f,239f)
        quadTo(288f,213f,279f,141f)
        cubicTo(300f,104f,267f,95f,248f,111f)
        quadTo(135f,70f,5f,113f)
    }
    private val quilt = Path().apply {
        moveTo(-15f,203f)
        cubicTo(-20f,157f,40f,182f,123f,185f)
        cubicTo(219f,189f,256f,146f,275f,193f)
        cubicTo(299f,246f,223f,254f,124f,253f)
        cubicTo(47f,253f,-20f,248f,-15f,203f)
    }
    private val hem = Path().apply {
        moveTo(-9f,197f)
        cubicTo(1f,166f,51f,202f,152f,195f)
        cubicTo(207f,194f,255f,164f,268f,190f)
    }
    private fun paint(color: Int): Paint {
        ink.color = color
        ink.style = Paint.Style.FILL
        return ink
    }

    private fun gleam(c: Canvas, x: Float, y: Float, size: Float) {
        c.save()
        c.translate(x,y)
        c.scale(size,size)
        c.drawPath(star,paint(0xffffe5a3.toInt()))
        c.restore()
    }

    fun sky(c: Canvas) {
        c.drawPath(moon,paint(0xffffd780.toInt()))
        gleam(c,35f,14f,.65f)
        gleam(c,-23f,80f,.52f)
        gleam(c,246f,65f,.92f)
        gleam(c,282f,25f,.56f)
        gleam(c,216f,6f,.42f)
        c.drawCircle(60f,45f,2f,paint(0xffbcd8eb.toInt()))
        c.drawCircle(270f,87f,2.6f,ink)
        c.drawCircle(233f,30f,2.2f,ink)
        c.drawPath(pillow,paint(0xffadbee3.toInt()))
        c.drawOval(-12f,110f,271f,244f,paint(0xffd9e4f5.toInt()))
    }

    fun blanket(c: Canvas, tuck: Float, breath: Float) {
        c.save()
        c.translate(0f,19f*(1f-tuck)-3.4f*breath)
        c.drawPath(quilt,paint(0xff397d82.toInt()))
        ink.style = Paint.Style.STROKE
        ink.strokeWidth = 11f
        ink.color = 0xff8ed1be.toInt()
        c.drawPath(hem,ink)
        gleam(c,27f,218f,.65f)
        gleam(c,91f,229f,.48f)
        gleam(c,147f,216f,.78f)
        gleam(c,201f,233f,.45f)
        gleam(c,243f,208f,.62f)
        c.drawOval(39f,174f,76f,199f,paint(0xffffc653.toInt()))
        c.drawOval(194f,171f,229f,196f,ink)
        c.restore()
    }
}
