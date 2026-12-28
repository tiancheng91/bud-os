package net.appsvc.bud.ui.child

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Color
import android.view.View
import android.view.ViewGroup.LayoutParams.*
import android.widget.LinearLayout
import net.appsvc.bud.Home
import net.appsvc.bud.R
import net.appsvc.bud.Session
import net.appsvc.bud.learning.FamilyPlay
import net.appsvc.bud.learning.LearningRun
import net.appsvc.bud.ui.Viewport

/** Native widgets are shipped once. Pack identifiers select a closed set of interactions. */
internal class CourseActivityView(home:Home,s:Session,v:Viewport):ChildViews(home,s,v) {
    fun build(run:LearningRun,c:FamilyPlay.Card)=line().apply {
        val flipped=run.revealed
        val size=if(small) 16 else 19
        put(label(c.title,size+4,ink,true,2))
        space(dp(6))
        when(c.mode) {
            "picture","han","read" -> {
                val word=when(c.mode) {
                    "picture" -> if(run.english && flipped)c.answer else c.title
                    "han" -> if(flipped)c.answer else "猜猜这个字"
                    else -> if(flipped)c.prompt else c.prompt.replace(c.answer,"＿")
                }
                put(Picture(home,c.arg).apply { contentDescription=c.title },dp(108),dp(if(small)78 else 105))
                put(label(word,if(word.length==1)46 else size+3,ink,true,4))
                if(c.mode!="read") put(label(c.prompt,size,ink,false,5))
                if(c.mode!="picture" || run.english) {
                    space(dp(6))
                    val button=when {
                        c.mode=="picture" -> if(flipped)"中文" else "English"
                        flipped -> "再猜一次"
                        c.mode=="han" -> "翻开汉字"
                        else -> "看看整句"
                    }
                    put(chip(R.drawable.u_book,button,ink,"#ffdf89"){run.interact()},MATCH_PARENT,touch)
                }
            }
            "task" -> {
                put(icon(R.drawable.art_book),dp(80),dp(65))
                put(label(if(flipped)c.arg else c.prompt,size,ink,false,5))
                space(dp(8))
                put(chip(R.drawable.u_check,if(flipped)"再看任务" else "看看提示",ink,"#ffdf89"){
                    run.interact()
                },MATCH_PARENT,touch)
            }
            "blocks" -> {
                put(label(c.prompt,size,ink,false,4))
                val n=run.count
                put(line(run.spread).apply {
                    repeat(n){
                        put(View(home).apply { background=box(colors[it],6) },dp(35),dp(22))
                        space(dp(2))
                    }
                },MATCH_PARENT,dp(if(run.spread)48 else 124))
                put(label("$n · ${run.numberLabel()}",size+3))
                put(line(true).apply {
                    for ((i,title) in listOf("拿走","换摆法","再放").withIndex()){
                        if(i>0)space(dp(4))
                        fill(label(title,14).apply {
                            background=box("#ffdf89")
                            tap(title){run.interact(i-1)}
                        })
                    }
                },MATCH_PARENT,touch)
            }
            "count","share","take" -> {
                put(label(c.prompt,size,ink,false,5))
                val total=if(c.mode=="count")c.target else 5
                (0 until total).chunked(3).forEach { row ->
                    put(line(true).apply {
                        for(i in row) {
                            val picked=run.marked and (1 shl i)!=0
                            val side=maxOf(touch,dp(58))
                            if(picked) put(label("✓",24,"#27755a").apply {
                                background=box("#ccebdc",18)
                                contentDescription="已经点过"
                            },side,side)
                            else put(Picture(home,"apple").apply {
                                if(run.count<c.target) tap("苹果 ${i+1}"){run.interact(i)}
                            },side,side)
                            space(dp(4))
                        }
                    },MATCH_PARENT,dp(66))
                }
                val n=run.count
                val line=when {
                    c.mode=="share" -> "送出 $n 个，还剩 ${total-n} 个"
                    n==total -> "一共 $n 个"
                    else -> "已选 $n 个"
                }
                put(label(line,20))
                if(n==c.target) put(label("换成身边的玩具再试试",14,muted))
            }
            else -> {
                put(icon(R.drawable.art_chick),dp(92),dp(if(small)62 else 90))
                put(label(c.prompt,size,ink,false,6))
                val low=(run.stage?.start ?: 0)<24
                val note=when {
                    low && c.skill=="vocabulary" -> "成人陪同，使用无小零件、不可吞咽的适龄物品"
                    low -> "宝宝转开或想休息，随时停下来"
                    else -> "放下屏幕，和家人一起玩"
                }
                space(dp(8))
                put(label(note,13,muted,false,3))
            }
        }
        if(run.hint.startsWith("朗读不可用"))put(label(run.hint,13,muted,false,2))
    }
    private val colors=listOf("#54b496","#eea73b","#ea7959","#80b2df","#bda0de")

    private class Picture(home:Home,val kind:String):View(home) {
        private val paint=Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(c:Canvas){
            super.onDraw(c)
            val k=minOf(width,height)/100f
            c.save()
            c.translate((width-100*k)/2,(height-100*k)/2)
            c.scale(k,k)
            fun dot(x:Int,y:Int,r:Int,color:String){
                paint.color=Color.parseColor(color)
                c.drawCircle(x.toFloat(),y.toFloat(),r.toFloat(),paint)
            }
            fun triangle(x:Int,y:Int,r:Int,color:String) {
                paint.color=Color.parseColor(color)
                c.drawPath(android.graphics.Path().apply {
                    moveTo(x.toFloat(),y.toFloat())
                    lineTo((x-r).toFloat(),(y+r*2).toFloat())
                    lineTo((x+r).toFloat(),(y+r*2).toFloat())
                    close()
                },paint)
            }
            when(kind){
                "apple" -> {
                    dot(60,15,10,"#50a957");dot(39,55,32,"#ed5c42");dot(61,55,32,"#ed5c42")
                    dot(27,42,6,"#ffd9aa")
                }
                "cat" -> {
                    triangle(24,8,15,"#f1a848");triangle(76,8,15,"#f1a848")
                    dot(50,55,38,"#f1a848");dot(34,50,5,"#32352d")
                    dot(66,50,5,"#32352d");dot(50,65,5,"#b65644")
                }
                "moon" -> {dot(49,51,39,"#f6ba42");dot(65,36,33,"#e4f6e7")}
                "sun" -> repeat(8) {dot(50,50,30,"#ffa212");dot(50,9,5,"#ffc64c");c.rotate(45f,50f,50f)}
                "hill" -> {triangle(38,15,35,"#5a9d71");triangle(69,33,27,"#7dc381")}
                "water" -> {triangle(50,6,28,"#56bdec");dot(50,61,28,"#56bdec");dot(39,65,6,"#dcf6fb")}
                "ball" -> {dot(50,50,42,"#50af9d");dot(46,42,31,"#ffc65a");dot(34,30,11,"#fff4c9")}
            }
            c.restore()
        }
    }
}
