package net.appsvc.bud.ui.child

import android.view.View
import android.view.ViewGroup.LayoutParams.*
import android.widget.ScrollView
import net.appsvc.bud.Home
import net.appsvc.bud.R
import net.appsvc.bud.Session
import net.appsvc.bud.learning.FamilyPlay
import net.appsvc.bud.learning.LearningPrefs
import net.appsvc.bud.learning.LearningRun
import net.appsvc.bud.learning.Lessons
import net.appsvc.bud.ui.Viewport

/** Same touch targets as the library. No timers or recorder owned by the view. */
internal class LearningPage(home:Home,s:Session,v:Viewport) : ChildViews(home,s,v) {
    private val prefs = s.prefs
    private val colors = listOf("#ffdfa0","#abe5d4","#dcd4ff","#c6eafb","#ffcbb9")
    private val art = mapOf(
        "sounds" to R.drawable.u_speaking, "babble" to R.drawable.u_heart,
        "speak" to R.drawable.u_mic, "english" to R.drawable.u_sparkles,
        "nursery" to R.drawable.u_music, "storybook" to R.drawable.u_book
    )
    private fun start(skill:String) {
        if (!session.startLearning(skill)) home.toast("现在无法开始，请检查家长设置")
    }
    fun choices() = line().apply {
        background=wash("#def4e6",cream)
        val family=LearningPrefs.familyMode(prefs)
        put(header(if(family) "分龄陪我学" else "启蒙学习",home::back),MATCH_PARENT,viewport.header)
        val split=viewport.splitContent
        val content=line(split).apply {
            pad(gap,dp(5))
            val topic=Lessons.topics[LearningPrefs.topic(prefs)] ?: "自动选主题"
            val minutes=LearningPrefs.minutes(prefs)
            val startCard=line(!split).apply {
                background=box("#ffdf89",24)
                if(split) pad(dp(6))
                if (split) fill(icon(R.drawable.art_chick))
                else put(icon(R.drawable.art_chick),dp(if(small)72 else 100),MATCH_PARENT)
                val info=line().apply {
                    put(label("陪我学",if(small)20 else 25))
                    space(dp(4))
                    put(label(if(family) LearningPrefs.stage(prefs)!!.let { "${it.name} · ${it.duration}" } else "$topic · $minutes 分钟",if(small)12 else 15,ink,false,if(split)2 else 1))
                }
                if(split) put(info) else fill(info)
                put(icon(R.drawable.u_play,ink),dp(28),dp(28))
                if(!split) space(dp(16))
                tap("陪我学"){start("")}
            }
            if (split) put(startCard,viewport.railWidth,MATCH_PARENT)
            else put(startCard,MATCH_PARENT,dp(if(small)85 else 118))
            space(dp(10))
            val options=line().apply {
                put(label(if(family) (if(LearningPrefs.stage(prefs)!!.start<24) "只给家长看，宝宝不用看屏幕" else "选一个，和家人一起试试") else if(prefs.getBoolean(LearningPrefs.VOICE,false)) "选一个，和芽芽一起玩" else
                    if(session.access.kids) "亲子共读 · 儿歌从本机播放" else "亲子共读",if(small)13 else 16,muted,false))
                val enabled=session.childSkills.toList()
                val usable=viewport.width-2*gap-(if(split) viewport.railWidth+dp(10) else 0)
                val columns=if(wide && (!split || usable>=dp(306)))3 else 2
                enabled.chunked(columns).forEachIndexed { i,row ->
                    space(dp(10))
                    put(line(true).apply {
                        for (j in 0 until columns) {
                            if (j>0) space(dp(10))
                            val key=row.getOrNull(j)
                            if (key==null) fill(View(home)) else {
                                val title=if(family) FamilyPlay.labels.getValue(key) else Lessons.skills.getValue(key)
                                fill(line().apply {
                                    background=box(colors[(i*columns+j)%colors.size],19)
                                    put(icon(art[key] ?: R.drawable.u_sun,ink),dp(25),dp(25))
                                    space(dp(5))
                                    put(label(title,if(small)14 else 17))
                                    tap(title){start(key)}
                                })
                            }
                        }
                    },MATCH_PARENT,dp(if(split && viewport.short)62 else if(small)76 else 92))
                }
                space(dp(13))
                put(label("家长可在「启蒙与成长」调整内容和朗读",13,muted,false,2))
                space(dp(10))
            }
            if(split) fill(ScrollView(home).apply {
                isFillViewport=true
                addView(options,MATCH_PARENT,WRAP_CONTENT)
            }) else put(options)
        }
        if(split) fill(content) else fill(ScrollView(home).apply { addView(content,MATCH_PARENT,WRAP_CONTENT) })
    }

    private fun familyView(run:LearningRun, card:FamilyPlay.Card)=line().apply {
        val quiet = run.quiet
        val fg = if (quiet) "#9ebeb0" else ink
        val bg = if (quiet) "#12241e" else "#d6efe3"
        if (quiet) setBackgroundColor(color("#000000")) else {
            background=wash("#ccefe9",cream)
            put(header(run.stage?.name ?: "家长带玩",home::back),MATCH_PARENT,viewport.header)
        }
        val body=line().apply {
            pad(gap,dp(8))
            if (quiet) {
                put(icon(R.drawable.u_heart,fg),dp(32),dp(32))
                space(dp(12))
                put(label(run.hint,16,fg,false,2))
            } else {
                put(CourseActivityView(home,session,viewport).build(run,card))
            }
        }
        val split=viewport.splitContent && !quiet
        val page=ScrollView(home).apply {
            isFillViewport=true
            addView(body,MATCH_PARENT,WRAP_CONTENT)
        }
        val actions=line().apply {
            pad(if(split)dp(6) else gap,dp(8))
            if (!quiet) {
                put(chip(R.drawable.u_headphones,if(run.canRead) "黑屏听提示" else "黑屏一起玩",cream,ink){
                    run.listen()
                },MATCH_PARENT,touch)
                space(dp(8))
            }
            val buttons=line(!split).apply {
                if (quiet) {
                    fill(chip(R.drawable.u_book,"提示",fg,bg,13){run.showPrompt()})
                    space(dp(5))
                    if (run.canRead) {
                        fill(chip(R.drawable.u_repeat,"再听",fg,bg,13){run.listen()})
                        space(dp(5))
                    }
                } else if(run.canSwitch) {
                    fill(chip(R.drawable.u_next,"换一个",fg,bg){run.advance()})
                    space(dp(6))
                }
                if (run.reading) {
                    fill(chip(R.drawable.u_check,"玩好了",fg,bg,13){run.finishFamily()})
                } else {
                    fill(chip(R.drawable.u_x,"结束",fg,bg,13){session.endChat()})
                }
            }
            val rows=if(split && run.canSwitch) 2*touch+dp(6) else touch
            put(buttons,MATCH_PARENT,rows)
        }
        if(split) fill(line(true).apply {
            fill(page)
            put(actions,viewport.railWidth,MATCH_PARENT)
        }) else {
            fill(page)
            put(actions)
        }
    }

    fun current(run:LearningRun)=run.familyCard?.let { familyView(run,it) } ?: line().apply {
        val lesson=run.lesson
        val name=lesson?.let { Lessons.skills[it.skill] } ?: "陪我学"
        val topic=lesson?.let { Lessons.topics[it.topic] }.orEmpty()
        background=wash(if(lesson?.skill=="storybook")"#e4defa" else "#d6f3ed",cream)
        put(header(name,home::back),MATCH_PARENT,viewport.header)
        fill(line(wide).apply {
            pad(gap,dp(4))
            fill(line().apply {
                fill(BudView(home,motion){session.speechLevel}.apply {
                    display(when {
                        session.capturing -> BudMotion.Mood.LISTEN
                        session.speaking -> BudMotion.Mood.TALK
                        run.singing -> BudMotion.Mood.MUSIC
                        else -> BudMotion.Mood.IDLE
                    })
                    if (session.canInterrupt) tap(if(session.canContinueAfterInterrupt)"打断芽芽并说话" else "结束陪伴"){
                        session.interruptChat()
                    }
                })
                val current = if (lesson?.skill=="nursery") "本地儿歌" else topic
                val progress = if (current.isEmpty()) "陪我学" else "$current · ${run.source} · 约 ${run.remaining} 分钟"
                put(label(progress,if(small)12 else 15,muted,false,2))
            },if(small)0.88f else 1.25f)
            fill(line().apply {
                put(line(true).apply {
                    if (session.capturing) put(ListeningWave(home,motion){session.micLevel}.apply {
                        visibility=View.VISIBLE
                    },dp(45),MATCH_PARENT)
                    else put(icon(if (run.singing) R.drawable.u_music else if (session.speaking)
                        R.drawable.u_speaking else R.drawable.u_book,ink),dp(17),dp(17))
                    space(dp(5))
                    put(label(if (session.speaking) "芽芽在说话" else run.hint,if(small)12 else 15,muted,false),WRAP_CONTENT)
                },MATCH_PARENT,dp(if(small)23 else 34))
                fill(ScrollView(home).apply {
                    isFillViewport=true
                    addView(label(run.line,if(small)16 else if(run.line.length>22)20 else 24,ink,true,48).apply {
                        setLineSpacing(0f,1.12f)
                    },MATCH_PARENT,WRAP_CONTENT)
                })
                if (session.keywordInterrupt && !session.capturing)
                    put(label("说“你好芽芽”打断",12,muted,false),MATCH_PARENT,dp(22))
                put(line(true).apply {
                    if (lesson != null) {
                        if (run.reading) {
                            fill(chip(R.drawable.u_check,"读完啦",cream,ink,if(small)12 else 15){run.readAloud()})
                        } else {
                            fill(chip(R.drawable.u_repeat,"再听",ink,"#ccebdc",if(small)12 else 15){run.advance(true)})
                        }
                        space(dp(5))
                        fill(chip(R.drawable.u_next,"跳过",ink,"#ffdf89",if(small)12 else 15){run.advance()})
                        space(dp(5))
                    }
                    fill(chip(R.drawable.u_x,"结束",ink,"#f5e8d4",if(small)12 else 15){session.endChat()})
                },MATCH_PARENT,touch)
                space(dp(5))
            },if (small)1.45f else 1.2f)
        })
    }
}
