package net.appsvc.bud.ui.child

import net.appsvc.bud.Home
import net.appsvc.bud.R
import net.appsvc.bud.Session
import net.appsvc.bud.ui.Viewport

import android.view.*
import android.view.ViewGroup.LayoutParams.*

internal class ConversationPage(home:Home,s:Session,v:Viewport):ChildViews(home,s,v) {
    private val message=label("",if(small)16 else 20,lines=256).apply {
        ellipsize=null
        setLineSpacing(0f,1.14f)
    }
    private val transcript=android.widget.ScrollView(home).apply {
        isFillViewport=true
        addView(message,MATCH_PARENT,WRAP_CONTENT)
    }
    private val wave = ListeningWave(home,motion){session.micLevel}
    private val mascot = BudView(home,motion){session.speechLevel}
    private val hint = label("",if(small)12 else 15,muted,false)
    private var glyphId = 0
    private val glyph = icon(R.drawable.u_mic,ink)
    private val signal = line(true).apply {
        val side=dp(if(small)18 else 22)
        put(glyph,side,side)
        space(dp(4))
        put(wave,dp(if(small)50 else 74),MATCH_PARENT)
        put(hint,WRAP_CONTENT,MATCH_PARENT)
    }

    fun update(){
        val mood = when {
            session.capturing -> BudMotion.Mood.LISTEN
            session.speaking -> BudMotion.Mood.TALK
            session.thinking -> BudMotion.Mood.THINK
            else -> BudMotion.Mood.IDLE
        }
        mascot.display(mood)
        val canInterrupt = session.canInterrupt
        mascot.isClickable = canInterrupt
        mascot.isFocusable = canInterrupt
        mascot.importantForAccessibility = if (canInterrupt)
            View.IMPORTANT_FOR_ACCESSIBILITY_YES else View.IMPORTANT_FOR_ACCESSIBILITY_NO
        mascot.contentDescription = when {
            !canInterrupt -> null
            session.canContinueAfterInterrupt -> "打断芽芽并说话"
            else -> "停止讲故事"
        }
        val symbol = when {
            session.speaking && session.cloudStory -> R.drawable.u_book
            session.speaking -> R.drawable.u_speaking
            session.thinking -> R.drawable.u_sparkles
            session.handingOff -> R.drawable.u_ear
            else -> 0
        }
        if (glyphId != symbol) {
            if (symbol != 0) glyph.setImageResource(symbol)
            glyphId = symbol
        }
        glyph.visibility = if (symbol == 0) View.GONE else View.VISIBLE
        glyph.contentDescription = when (symbol) {
            R.drawable.u_book -> "正在讲故事"
            R.drawable.u_speaking -> "正在说话"
            R.drawable.u_sparkles -> if(session.cloudStory) "正在编故事" else "正在想"
            else -> null
        }
        val caption = when {
            session.capturing && session.following -> "可直接接着说"
            session.capturing -> "我在听"
            session.handingOff -> "听到啦"
            session.keywordInterrupt -> if(session.canContinueAfterInterrupt) "说“你好芽芽”打断" else "说“你好芽芽”停止"
            canInterrupt -> if(session.canContinueAfterInterrupt) "点芽芽可打断" else "点芽芽停止"
            session.cloudStory && session.speaking -> "芽芽在讲故事"
            session.cloudStory && session.thinking -> "正在编故事…"
            session.speaking -> "芽芽在说话"
            session.thinking -> "想一想…"
            else -> ""
        }
        if (hint.text != caption) hint.text = caption
        signal.visibility = if (caption.isEmpty()) View.INVISIBLE else View.VISIBLE
        wave.visibility = if (session.capturing) View.VISIBLE else View.GONE
        if (message.text != session.chat) {
            message.text = session.chat
            transcript.post { transcript.scrollTo(0,if(session.cloudStory)0 else message.height) }
        }
    }
    fun build():View {
        val prompt=session.story
        val chat=prompt==null
        if (chat) {
            mascot.setOnClickListener {
                if (session.speaking || session.thinking) session.interruptChat()
            }
            mascot.isClickable = false
            mascot.isFocusable = false
            update()
        } else if (prompt?.waiting == true) {
            mascot.display(BudMotion.Mood.LISTEN)
        }
        val title=if(session.cloudStory)"芽芽讲故事" else if(chat)"和芽芽聊聊" else "亲子故事时间"
        return line().apply{
            background=wash(if(chat)"#c6edfb" else "#e2dcfe",cream)
            put(header(title,home::back),MATCH_PARENT,viewport.header)
            fill(line(wide).apply {
                pad(gap,dp(4))
                if(chat && !wide && !small){
                    // Keep controls in the same group as the prompt on tall phones.
                    setPadding(gap,dp(6),gap,(viewport.height*.14f).toInt())
                }
                fill(mascot,if(wide).78f else if(chat && !small)1.38f else .92f)
                fill(line().apply{
                    if(prompt==null) {
                        if(!wide && !small)space(dp(10))
                        put(signal,MATCH_PARENT,dp(if(small)22 else 34))
                        fill(transcript)
                        if(!small)space(dp(12))
                        put(chip(R.drawable.u_x,if(session.cloudStory)"结束故事" else "结束对话",cream,ink){session.endChat()},
                            minOf(dp(if(small)148 else 184),viewport.width-2*gap),touch)
                    }else{
                        fill(label(prompt.question,if(small)16 else 20,lines=3))
                        val hint=when {
                            !prompt.waiting->"芽芽在说话…"
                            session.listening->"出声或点一下回应"
                            else->"点一下回应 · 等 10 秒"
                        }
                        put(label(hint,if(small)13 else 15,muted,false),MATCH_PARENT,dp(30))
                        put(line(true).apply{
                            fill(chip(R.drawable.u_heart,"回应芽芽",ink,"#d5f0e6"){
                                if(prompt.waiting)session.answerStory()
                            }.apply{isEnabled=prompt.waiting;alpha=if(prompt.waiting)1f else .55f})
                            space(dp(6))
                            fill(chip(R.drawable.u_next,if(session.lastInQueue)"结束" else "下一集",cream,ink){session.continueStory()})
                        },MATCH_PARENT,touch)
                        put(label("暂停播放",14).tap("暂停播放"){session.pause()},MATCH_PARENT,touch)
                    }
                    space(dp(8))
                },if(wide)1.2f else if(chat && small)1.28f else 1f)
            })
        }
    }
}
