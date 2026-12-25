package net.appsvc.bud.ui.child

import net.appsvc.bud.Home
import net.appsvc.bud.R
import net.appsvc.bud.Session
import net.appsvc.bud.ui.Viewport

import android.text.InputFilter
import android.view.*
import android.view.ViewGroup.LayoutParams.*
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.*

internal class ConversationPage(home:Home,s:Session,v:Viewport):ChildViews(home,s,v) {
    private val message=label("",if(small)16 else 20,lines=4)
    private val wave = ListeningWave(home,motion){session.micLevel}
    fun update(){
        message.text=session.chat
        wave.visibility=if(session.capturing)View.VISIBLE else View.GONE
    }
    fun build():View {
        val prompt=session.story
        val chat=prompt==null
        val art=icon(R.drawable.art_bud)
        val title=if(chat)"和芽芽聊聊" else "亲子故事时间"
        return line().apply{
            background=wash(if(chat)"#c6edfb" else "#e2dcfe",cream)
            put(header(title,home::back),MATCH_PARENT,viewport.header)
            fill(line(wide).apply {
                pad(gap,dp(4))
                if(chat && !wide && !small){
                    // Keep controls in the same group as the prompt on tall phones.
                    setPadding(gap,dp(6),gap,(viewport.height*.14f).toInt())
                }
                fill(art,if(wide).78f else if(chat && !small)1.38f else .92f)
                fill(line().apply{
                    if(prompt==null) {
                        update()
                        if(!wide && !small)space(dp(10))
                        put(wave,MATCH_PARENT,dp(if(small)22 else 34))
                        fill(message)
                        if(!small)space(dp(12))
                        put(line(true).apply{
                            fill(chip(R.drawable.u_search,"文字点歌",ink,"#d5f0e6"){entry()})
                            space(dp(8))
                            fill(chip(R.drawable.u_x,"结束对话",cream,ink){session.endChat()})
                        },MATCH_PARENT,touch)
                    }else{
                        fill(label(prompt.question,if(small)16 else 20,lines=3))
                        val hint=when {
                            !prompt.waiting->"芽芽在说话…"
                            session.listening->"出声或点一下 · 等 8 秒"
                            else->"点一下回应 · 等 8 秒"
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
            if(chat)art.pop()
        }
    }

    private fun entry() {
        // Stop the previous turn before the keyboard is opened. Discard
        // delayed results so they cannot replace the text field.
        session.endChat()
        home.requestSong()
    }

    fun textRequest():View {
        val field=EditText(home).apply{
            setSingleLine()
            hint="例如，播放舒缓的儿歌"
            setTextColor(color(ink))
            setHintTextColor(color(muted))
            imeOptions=EditorInfo.IME_ACTION_GO
            filters=arrayOf(InputFilter.LengthFilter(64))
        }
        fun submit(){
            val text=field.text.toString().trim()
            if(text.isEmpty())return
            home.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(field.windowToken,0)
            session.askLibrary(text)
        }
        field.setOnEditorActionListener { _,action,_ ->
            if(action==EditorInfo.IME_ACTION_GO){submit();true}else false
        }
        return ScrollView(home).apply{
            setBackgroundColor(color(cream))
            addView(line().apply{
                gravity=Gravity.TOP
                pad(gap,0)
                put(header("文字点歌",home::back),MATCH_PARENT,touch)
                put(field,MATCH_PARENT,touch)
                space(dp(8))
                put(chip(R.drawable.u_play,"点播",cream,ink){submit()},MATCH_PARENT,touch)
                put(label("按曲名、歌手、专辑或风格点歌",14,muted,false),MATCH_PARENT,touch)
            })
            field.post{
                if(field.isAttachedToWindow) {
                    field.requestFocus()
                    home.getSystemService(InputMethodManager::class.java).showSoftInput(field,0)
                }
            }
        }
    }
}
