package net.appsvc.bud.ui.child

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
                put(PlaySketch(home,c.arg).apply {
                    tap(c.title){ if(c.mode!="picture" || run.english) run.interact() else replay() }
                },dp(108),dp(if(small)78 else 105))
                if(c.mode!="picture" || word!=c.title)
                    put(label(word,if(word.length==1)46 else size+3,ink,true,4).apply {
                        alpha=0f
                        translationY=dp(6).toFloat()
                        animate().alpha(1f).translationY(0f).setDuration(250).start()
                    })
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
                put(PlaySketch(home,"blocks",n,run.spread,run.lastAction).apply {
                    contentDescription="积木 $n 块"
                },MATCH_PARENT,dp(126))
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
                            put(PlaySketch(home,if(picked)"stamp" else "apple",
                                play=run.lastAction==i).apply {
                                contentDescription=if(picked)"已经点过" else "苹果 ${i+1}"
                                if(!picked && run.count<c.target) tap("苹果 ${i+1}"){run.interact(i)}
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
}
