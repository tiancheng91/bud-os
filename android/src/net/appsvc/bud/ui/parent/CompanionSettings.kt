package net.appsvc.bud.ui.parent

import android.view.WindowManager.LayoutParams.FLAG_SECURE
import android.widget.*
import java.util.Calendar
import net.appsvc.bud.Home
import net.appsvc.bud.R
import net.appsvc.bud.Session
import net.appsvc.bud.voice.ChildAge
import net.appsvc.bud.voice.Skill
import net.appsvc.bud.voice.VoiceProfile
import net.appsvc.bud.parent.ParentKey
import net.appsvc.bud.reminders.Reminders

internal class CompanionSettings(home: Home, private val s: Session, private val reload: () -> Unit) : ParentViews(home) {
    private val prefs = s.prefs
    private val app = home.applicationContext
    private fun message(text: String) = Toast.makeText(home,text,Toast.LENGTH_SHORT).show()

    private fun LinearLayout.toggle(skill: Skill, icon: Int) {
        val on = skill.enabled(prefs)
        item(icon, skill.title, checked = on) {
            prefs.edit().putBoolean(skill.key,!on).apply()
            if (on && skill == Skill.REMINDER) Reminders.cancel(app,null) {}
            s.resetVoice()
            reload()
        }
    }

    fun show(body: LinearLayout, birthday: () -> Unit, reminders: () -> Unit) = with(body) {
        val months = ChildAge.months(prefs.getString(ChildAge.KEY,null))
        card {
            item(R.drawable.u_sun,"宝宝生日",ChildAge.label(months), select = birthday)
            note("选填。生日只存本机，芽芽按年龄段调整用词和故事长短。陪伴阶段可在「AI 语音与对话」手动选。")
        }
        note("陪伴学习 · 随对话自然使用")
        card {
            toggle(Skill.WHY,R.drawable.u_book)
            toggle(Skill.SPEAK,R.drawable.u_mic)
            toggle(Skill.ENGLISH,R.drawable.u_headphones)
            val cloud = prefs.getBoolean(VoiceProfile.CLOUD,false)
            item(R.drawable.u_book,"云故事书",checked = cloud) {
                if (!cloud && ParentKey(home).fingerprint == null) message("请在 AI 语音与对话里先保存密钥")
                else {
                    prefs.edit().putBoolean(VoiceProfile.CLOUD,!cloud).apply()
                    s.resetVoice()
                    reload()
                }
            }
        }
        note("关闭专项引导仍可普通聊天。云故事书与「允许云故事」共用授权，由 DeepSeek 生成和朗读，可能收费。")
        note("生活小工具")
        card {
            toggle(Skill.CLOCK,R.drawable.u_sun)
            toggle(Skill.CALCULATOR,R.drawable.u_settings)
            item(R.drawable.u_moon,"定时提醒",if (Skill.REMINDER.enabled(prefs)) "已开启" else "未开启", select = reminders)
        }
        note("语音提问需开启在线对话。看时间、计算和计时由本机完成。")
    }

    fun birthday(body: LinearLayout, back: () -> Unit) = with(body) {
        home.window.addFlags(FLAG_SECURE)
        val date = prefs.getString(ChildAge.KEY,null)
        note("只保存在这台设备，在线对话和云故事只使用大致阶段。")
        val picker = DatePicker(home, null, 0, R.style.BirthdayPicker).apply {
            maxDate = System.currentTimeMillis()
            minDate = Calendar.getInstance().apply { add(Calendar.YEAR,-18) }.timeInMillis
            if (ChildAge.months(date) != null) {
                val (y,m,d) = date!!.split("-").map { it.toInt() }
                updateDate(y,m-1,d)
            }
        }
        put(picker)
        fun save(value: String?) {
            prefs.edit().putString(ChildAge.KEY,value).apply()
            s.resetVoice()
            back()
        }
        action("保存生日",true) {
            picker.clearFocus()
            val value = ChildAge.format(picker.year,picker.month+1,picker.dayOfMonth)
            if (ChildAge.months(value) != null) save(value) else message("请选择有效生日")
        }
        if (date != null) action("清除生日") { save(null) }
    }

    fun reminders(body: LinearLayout, exact: () -> Unit) = with(body) {
        home.window.addFlags(FLAG_SECURE)
        card { toggle(Skill.REMINDER,R.drawable.u_moon) }
        note("可以说“十分钟后提醒我喝水”“明天早上八点提醒我”“还有哪些提醒”或“取消喝水提醒”。只提醒一次，关闭会清空待办。")
        note("到点轻响一声。开启在线对话后，会提前用 DeepSeek 合成提醒语音，可能收费。合成失败只响提示音。跟随系统媒体音量，不开麦、不亮屏。")
        if (Skill.REMINDER.enabled(prefs)) {
            if (!Reminders.exact(app)) {
                note("系统可能延迟提醒。如需准时响起，请允许闹钟和提醒。")
                action("去系统允许精确提醒",onClick = exact)
            }
            note("快速倒计时 · 无需开麦")
            card {
                choices(listOf("1 分钟","5 分钟","10 分钟"),-1) { i ->
                    val data = org.json.JSONObject().put("op","reminder_set").put("seconds",listOf(60,300,600)[i])
                    Reminders.command(app,data,{ true }) { message(it); if (body.isAttachedToWindow) reload() }
                }
            }
            note("待提醒 · 点击取消")
            val tasks = line()
            put(tasks)
            fun refresh() {
                Reminders.list(app) { entries ->
                    if (body.isAttachedToWindow) {
                        tasks.removeAllViews()
                        if (entries.isEmpty()) tasks.note("暂无提醒")
                        else tasks.card {
                            entries.forEach { task ->
                                item(R.drawable.u_moon,task.title(),"取消") {
                                    Reminders.cancel(app,task.id) { if (body.isAttachedToWindow) reload() }
                                }
                            }
                        }
                        entries.firstOrNull { it.due > System.currentTimeMillis() }?.let {
                            body.postDelayed({ if (body.isAttachedToWindow) refresh() }, (it.due-System.currentTimeMillis()+800).coerceIn(1000,60000))
                        }
                    }
                }
            }
            body.post { refresh() }
        }
    }
}
