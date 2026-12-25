package net.appsvc.bud

import android.content.Context
import android.graphics.*
import android.view.View

// Native drawing based on the supplied 240 by 112 mascot paths.
class Bud(ctx:Context, private val mode:String): View(ctx) {
    private val ink=Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap=Paint.Cap.ROUND }
    private fun paint(hex:String, width:Float=0f):Paint {
        ink.shader=null
        ink.color=Color.parseColor("#$hex")
        ink.style=if(width==0f)Paint.Style.FILL else Paint.Style.STROKE
        ink.strokeWidth=width
        return ink
    }
    override fun onDraw(c:Canvas){
        super.onDraw(c)
        val scale=minOf(width/240f,height/112f)
        c.translate((width-240*scale)/2,0f)
        c.scale(scale,scale)
        c.drawOval(65f,95f,175f,107f,paint("20123e33"))
        fun spark(x:Float,y:Float,r:Float) {
            val p=Path()
            p.moveTo(x,y-r)
            p.quadTo(x,y,x+r,y);p.quadTo(x,y,x,y+r)
            p.quadTo(x,y,x-r,y);p.quadTo(x,y,x,y-r)
            c.drawPath(p,paint("f39b35"))
        }
        spark(38f,41f,12f);spark(194f,75f,10f)
        c.drawCircle(49f,77f,3f,paint("f39b35"))
        c.drawPath(Path().apply{moveTo(184f,39f);lineTo(184f,24f);lineTo(197f,21f);lineTo(197f,35f)},paint("448669",4f))
        c.drawOval(174f,36f,186f,44f,paint("448669"))
        c.drawOval(187f,32f,199f,40f,ink)
        c.drawPath(Path().apply{
            moveTo(120f,30f);quadTo(121f,6f,97f,4f);quadTo(95f,23f,120f,25f)
            quadTo(129f,0f,148f,5f);quadTo(146f,23f,120f,25f)
        },paint("3c9d63"))
        c.drawPath(Path().apply{moveTo(66f,68f);cubicTo(66f,9f,174f,9f,174f,68f)},paint("16493c",9f))
        paint("ffdf83").shader=LinearGradient(100f,30f,115f,99f,0xffffdf83.toInt(),0xffff9648.toInt(),Shader.TileMode.CLAMP)
        c.drawPath(Path().apply{
            moveTo(70f,76f);cubicTo(70f,48f,95f,30f,120f,30f);cubicTo(145f,30f,170f,48f,170f,76f)
            quadTo(170f,103f,120f,103f);quadTo(70f,103f,70f,76f)
        },ink)
        for(d in listOf(-1f,1f)){
            val x=120+52*d
            c.drawRoundRect(x-10,55f,x+10,89f,10f,10f,paint("195846"))
            c.drawLine(x+3*d,64f,x+3*d,78f,paint("86d29e",4f))
            val eye=120+20*d
            c.drawLine(eye+2*d,77f,eye+10*d,77f,paint("fa8255",7f))
            if(mode=="play")c.drawPath(Path().apply{moveTo(eye-5,66f);quadTo(eye,58f,eye+5,66f)},paint("183f33",6f))
            else c.drawLine(eye,61f,eye,68f,paint("183f33",6f))
        }
        if(mode=="listen")c.drawOval(115f,69f,125f,83f,paint("173a31"))
        else c.drawPath(Path().apply{moveTo(113f,73f);quadTo(120f,83f,127f,73f)},paint("173a31",4f))
    }
}
