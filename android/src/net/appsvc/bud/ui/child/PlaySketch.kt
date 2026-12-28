package net.appsvc.bud.ui.child

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.sin

/** Short, touch-driven illustrations. No idle frame loop or bitmap cache. */
internal class PlaySketch(context:Context, private val kind:String, private val count:Int=0,
    private val spread:Boolean=false, private val action:Int?=null, private val play:Boolean=true):View(context) {
    private val pen=Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap=Paint.Cap.ROUND
        strokeJoin=Paint.Join.ROUND
    }
    private val path=Path()
    private val ink=0xff42382f.toInt()
    private val gold=0xffffc351.toInt()
    private val jade=0xff65cba7.toInt()
    private val coral=0xffff8066.toInt()
    private val sky=0xff73c5ed.toInt()
    private val cream=0xfffff4cf.toInt()
    private val palette=intArrayOf(jade,gold,coral,sky,0xffc5a2ed.toInt())
    private var t=1f
    private var animator:ValueAnimator?=null

    override fun onAttachedToWindow(){
        super.onAttachedToWindow()
        if(play) replay()
    }
    fun replay(){
        animator?.cancel()
        animator=ValueAnimator.ofFloat(0f,1f).apply {
            duration=if(kind=="blocks" || kind=="stamp") 400L else 670L
            interpolator=LinearInterpolator()
            addUpdateListener { t=it.animatedFraction; invalidate() }
            start()
        }
    }
    override fun onDetachedFromWindow(){
        animator?.cancel()
        animator=null
        super.onDetachedFromWindow()
    }
    private fun brush(color:Int,stroke:Float=0f):Paint {
        pen.color=color
        pen.strokeWidth=stroke
        pen.style=if(stroke>0) Paint.Style.STROKE else Paint.Style.FILL
        return pen
    }
    private fun Canvas.shape(color:Int) {
        path.close()
        drawPath(path,brush(color))
        drawPath(path,brush(ink,3.1f))
    }
    private fun Canvas.face(y:Float) {
        val blink=(1f-kotlin.math.abs(t-.55f)*10f).coerceAtLeast(0f)
        for(i in -1..1 step 2){
            val x=50f+i*11
            val h=4f-3f*blink
            drawOval(x-2.7f,y-h,x+2.7f,y+h,brush(ink))
            drawOval(50+i*18f-4,y+4,50+i*18f+4,y+9,brush(0x77ff7972))
        }
        drawArc(45f,y,55f,y+9,10f,160f,false,brush(ink,2.3f))
    }
    override fun onDraw(canvas:Canvas)=with(canvas) {
        val unit=minOf(this@PlaySketch.width/(if(kind=="blocks") 180f else 100f),this@PlaySketch.height/100f)
        save()
        translate(this@PlaySketch.width/2f-50*unit,this@PlaySketch.height/2f-50*unit)
        scale(unit,unit)
        val hop=sin(t*3.141593f).coerceAtLeast(0f)
        if(kind=="blocks") blocks(hop) else {
            drawOval(24f+hop*6,87f,76f-hop*6,94f,brush(0x18362916))
            translate(0f,-hop*7)
            rotate(sin(t*6.283185f)*(if(kind=="ball") 25 else 8),50f,50f)
            scale(.94f-hop*.04f,.94f+hop*.04f,50f,50f)
            picture()
        }
        restore()
    }
    private fun Canvas.picture(){
        path.rewind()
        when(kind){
            "stamp" -> {
                if(t<.32f){
                    scale(1-t*2,1-t*2,50f,50f)
                    apple()
                    return
                }
                val p=((t-.32f)/.68f).coerceIn(0f,1f)
                val size=p+.38f*sin(p*3.141593f)
                scale(size,size,50f,50f)
                drawCircle(50f,50f,35f,brush(jade))
                drawCircle(50f,50f,35f,brush(ink,3f))
                path.moveTo(31f,51f);path.lineTo(45f,64f);path.lineTo(70f,36f)
                drawPath(path,brush(cream,8f))
                return
            }
            "apple" -> { apple();return }
            "cat" -> {
                path.moveTo(14f,42f);path.quadTo(11f,5f,18f,12f)
                path.lineTo(37f,26f);path.quadTo(50f,23f,64f,26f)
                path.quadTo(86f,4f,86f,17f);path.lineTo(85f,42f)
                path.cubicTo(111f,103f,-11f,103f,14f,42f)
                shape(gold)
                for(i in -1..1 step 2){
                    drawLine(50+i*26f,55f,50+i*45f,51f,brush(ink,2f))
                    drawLine(50+i*26f,61f,50+i*44f,65f,brush(ink,2f))
                }
            }
            "triangle" -> {
                path.moveTo(50f,12f);path.lineTo(93f,84f);path.lineTo(7f,84f)
                shape(gold)
            }
            "square" -> {
                path.addRoundRect(15f,16f,85f,86f,4f,4f,Path.Direction.CW)
                shape(jade)
            }
            "moon" -> {
                path.moveTo(53f,12f)
                path.cubicTo(-12f,19f,9f,112f,84f,75f)
                path.cubicTo(48f,76f,32f,42f,53f,12f)
                shape(gold)
                drawCircle(72f,31f,6f,brush(gold))
                drawCircle(87f,45f,3f,brush(gold))
                save();translate(13f,30f);scale(.45f,.45f);face(52f);restore()
                return
            }
            "hill" -> {
                path.moveTo(4f,81f);path.quadTo(36f,-29f,58f,48f)
                path.quadTo(77f,4f,96f,81f);shape(jade)
            }
            "water" -> {
                path.moveTo(50f,9f);path.cubicTo(-59f,120f,159f,120f,50f,9f)
                shape(sky)
            }
            else -> {
                val sun=kind=="sun"
                if(sun){
                    save()
                    rotate(t*45,50f,50f)
                    repeat(8){
                        drawLine(50f,9f,50f,15f,brush(ink,4f))
                        rotate(45f,50f,50f)
                    }
                    restore()
                }
                path.addCircle(50f,51f,if(sun)29f else 37f,Path.Direction.CW)
                shape(if(kind=="circle") coral else gold)
                if(kind=="ball") {
                    path.rewind();path.moveTo(16f,39f);path.quadTo(43f,52f,77f,27f)
                    drawPath(path,brush(jade,9f))
                }
                drawOval(30f,31f,40f,37f,brush(cream))
            }
        }
        face(if(kind=="triangle" || kind=="hill") 60f else 53f)
    }
    private fun Canvas.apple(){
        path.rewind()
        path.moveTo(49f,31f)
        path.cubicTo(-14f,4f,8f,105f,50f,85f)
        path.cubicTo(95f,104f,112f,3f,49f,31f)
        shape(coral)
        drawLine(50f,31f,45f,13f,brush(ink,4f))
        path.rewind();path.moveTo(49f,24f)
        path.quadTo(53f,6f,75f,13f);path.quadTo(66f,29f,49f,24f)
        shape(jade)
        drawOval(25f,37f,34f,47f,brush(cream))
        face(56f)
    }
    private fun Canvas.blocks(hop:Float){
        drawLine(-30f,95f,130f,95f,brush(0x4443382f,2f))
        val removing=action == -1 && t<1f
        val p=t*t*(3-2*t)
        val mix=if(action==0) (if(spread)p else 1-p) else if(spread)1f else 0f
        repeat(count+if(removing)1 else 0){ i ->
            val old=when(action){1->count-1; -1->count+1;else->count}
            val center=(old+(count-old)*p-1)/2
            val x=50+(i-center)*32*mix
            val y=85f-i*17f*(1-mix)
            save()
            translate(x,y)
            if(removing && i==count){
                translate(0f,-24*t);scale(1-t,1-t)
            } else if(action==1 && i==count-1){
                translate(0f,-(y-9)*(1-t*t)+4*hop)
                rotate(-10*(1-t))
            } else if(action==0) translate(0f,-8*hop)
            rotate(if(i%2==0)1.4f else -1.4f)
            drawRoundRect(-14f,-8f,14f,8f,3f,3f,brush(palette[i]))
            drawRoundRect(-14f,-8f,14f,8f,3f,3f,brush(ink,1.5f))
            translate(-20f,-21f);scale(.4f,.4f);face(50f)
            restore()
        }
    }
}
