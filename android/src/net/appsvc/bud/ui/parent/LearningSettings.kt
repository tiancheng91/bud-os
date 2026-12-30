package net.appsvc.bud.ui.parent

import android.widget.LinearLayout
import java.util.Locale
import kotlin.concurrent.thread
import mobile.Mobile
import net.appsvc.bud.Home
import net.appsvc.bud.R
import net.appsvc.bud.Session
import net.appsvc.bud.learning.FamilyPlay
import net.appsvc.bud.learning.CourseStore
import net.appsvc.bud.learning.LearningPrefs
import net.appsvc.bud.learning.Lessons
import net.appsvc.bud.parent.ParentKey
import net.appsvc.bud.ui.parent.ParentPanel.Page
import net.appsvc.bud.voice.ChildAge
import net.appsvc.bud.voice.Stage

internal class LearningSettings(home: Home, private val s: Session, private val panel: ParentPanel) : ParentViews(home) {
    private val prefs = s.prefs

    fun render(body: LinearLayout) = with(body) {
        val age = ChildAge.months(prefs.getString(ChildAge.KEY, null))
        val duration = LearningPrefs.durations
        val topics = Lessons.topics
        val topic = LearningPrefs.topic(prefs)
        val stage=LearningPrefs.stage(prefs)
        val family=LearningPrefs.familyMode(prefs)
        card {
            val manual=prefs.getInt(LearningPrefs.STAGE,-1)>=0
            item(R.drawable.u_heart,"分龄陪我学",stage?.name ?: "超出分龄范围",checked=family,enabled=stage!=null) {
                set(FamilyPlay.KEY,!family)
                panel.refreshSettings()
            }
            item(R.drawable.u_book,"选择阶段",if(manual)"家长指定" else "跟随生日或成长阶段") {
                val names=listOf("自动 · 生日优先")+FamilyPlay.stages.map { it.name }
                android.app.AlertDialog.Builder(home).setTitle("课程阶段")
                    .setItems(names.toTypedArray()) { _,index ->
                        if (!isAttachedToWindow) return@setItems
                        val edit=prefs.edit().putInt(LearningPrefs.STAGE,FamilyPlay.stages.getOrNull(index-1)?.start ?: -1)
                        if(index>0) edit.putBoolean(FamilyPlay.KEY,true)
                        edit.apply()
                        panel.refreshSettings()
                    }.show()
            }
            if (family && stage!=null) {
                note("单轮最多 ${stage.duration}，不自动连播。活动类型在启蒙技能里选择。")
                note(stage.weights.entries.joinToString(" · "){ "${FamilyPlay.labels[it.key]} ${it.value*10}%" })
                if(stage.start>=24) {
                    val key=LearningPrefs.skillKey("english")
                    item(R.drawable.u_sparkles,"图卡和积木英语",checked=flag(key), readBack = { flag(key) }) {
                        set(key,!flag(key))
                    }
                }
            }
        }
        if (family && stage!=null) courseManager(stage)
        if (!family) note("常规陪我学 · 每次陪伴时长")
        card {
            gap(6)
            if (!family) choices(duration.map { "$it 分钟" }, duration.indexOf(LearningPrefs.minutes(prefs))) {
                prefs.edit().putInt(LearningPrefs.MINUTES, duration[it]).apply()
                panel.refreshSettings()
            }
            gap(6)
            item(R.drawable.u_sun, "宝宝生日", if (age == null) "跟随「${Stage.read(prefs).title}」"
                else ChildAge.label(age)) { panel.show(Page.BIRTHDAY) }
            if (!family) item(R.drawable.u_sparkles, "学习主题", topics[topic] ?: "自动挑选") { panel.show(Page.TOPICS) }
            item(R.drawable.u_book, "启蒙技能", "${s.childSkills.size} 项可用") {
                panel.show(Page.LESSONS)
            }
        }
        card {
            item(R.drawable.u_heart, "记录陪伴内容", checked = flag(LearningPrefs.MEMORY), readBack = { flag(LearningPrefs.MEMORY) }) {
                set(LearningPrefs.MEMORY, !flag(LearningPrefs.MEMORY))
            }
            note("仅在本机保留近 30 天播完或共读的内容，帮助安排复习。关闭后停止记录和使用，旧记录可清空。")
            item(R.drawable.u_book, "成长记录", "最近学了什么") { panel.show(Page.GROWTH) }
        }
        note("语音与隐私")
        card {
            if (!family) {
            val ai = flag(LearningPrefs.AI)
            item(R.drawable.u_sparkles, "AI 编排陪伴", checked = ai, readBack = { flag(LearningPrefs.AI) }) {
                if (!flag(LearningPrefs.AI) && ParentKey(home).fingerprint == null)
                    toast("请到「AI 语音与对话」先保存 DeepSeek 密钥")
                else {
                    set(LearningPrefs.AI, !flag(LearningPrefs.AI))
                }
            }
            note("点「陪我学」时请 DeepSeek 按年龄段、时长和候选内容安排一次，可能收费。断网时本机安排。")
            }
            val local = LearningPrefs.local(prefs)
            item(R.drawable.u_speaking, "离线课程朗读", checked = local, readBack = { LearningPrefs.local(prefs) }) {
                set(LearningPrefs.LOCAL, !LearningPrefs.local(prefs))
            }
            note("首次朗读需联网下载约 3.7 MB，之后可离线播放。语音包独立于学习语音缓存。")
            val voice = flag(LearningPrefs.VOICE)
            item(R.drawable.u_speaking, "允许联网补充朗读", checked = voice, readBack = { flag(LearningPrefs.VOICE) }) {
                if (!flag(LearningPrefs.VOICE) && ParentKey(home).fingerprint == null)
                    toast("请到「AI 语音与对话」先保存 DeepSeek 密钥")
                else {
                    set(LearningPrefs.VOICE, !flag(LearningPrefs.VOICE))
                }
            }
            note("未使用离线语音时，可使用缓存或将短句交给 DeepSeek 朗读，可能收费。关闭两种朗读即可亲子共读。")
            item(R.drawable.u_folder, "学习语音缓存", "查看或清理") { panel.show(Page.LESSON_CACHE) }
        }
    }

    fun topics(body: LinearLayout) = with(body) {
        val selected = LearningPrefs.topic(prefs)
        fun choose(id: String) {
            prefs.edit().putString(LearningPrefs.TOPIC, id).apply()
            panel.back()
        }
        note("指定后每次都用这个主题，想换着学可选「自动挑选」。")
        card {
            item(R.drawable.u_sparkles, "自动挑选", if (selected.isEmpty()) "已选" else "") { choose("") }
            for ((id, name) in Lessons.topics)
                item(R.drawable.u_book, name, if (selected == id) "已选" else "") { choose(id) }
        }
    }

    private fun LinearLayout.courseManager(stage:FamilyPlay.Stage) {
        val app=home.applicationContext
        card {
            val status=label("正在检查扩展包…")
            put(status)
            fun reload() {
                CourseStore.disk.execute {
                    val extra=CourseStore.extra(app,stage)
                    home.runOnUiThread {
                        status.text=if(extra==null) "${stage.name} · 使用内置课程" else
                            "${stage.name} · 扩展 v${extra.revision} · ${extra.cards.size} 项"
                    }
                }
            }
            reload()
            var expanded=false
            val editor=line()
            action("管理当前阶段扩展包") {
                expanded=!expanded
                editor.visibility=if(expanded) android.view.View.VISIBLE else android.view.View.GONE
            }
            put(editor)
            editor.visibility=android.view.View.GONE
            with(editor) {
                note("只安装可信来源。限 128 KiB，换包前校验。扩展提示在允许朗读时可能发送给语音服务。")
                val address=field("HTTPS 直链 # SHA-256（无空格）",limit=2048)
                val done:(String)->Unit={ message ->
                    home.runOnUiThread {
                        if (status.isAttachedToWindow) {
                            toast(message)
                            reload()
                        }
                    }
                }
                action("下载并安装") {
                    status.text="正在下载和校验…"
                    CourseStore.install(app,stage,address.text.toString().trim(),done)
                }
                action("移除扩展，保留内置课程") {
                    CourseStore.remove(app,stage,done)
                }
            }
        }
    }

    fun skills(body: LinearLayout) = with(body) {
        val enabled = LearningPrefs.enabled(prefs)
        val family=LearningPrefs.familyMode(prefs)
        if (enabled.isEmpty()) note("全部关闭后，孩子看不到「陪我学」。")
        note("这里只调整学习活动，普通聊天技能在「陪伴与技能」设置。")
        val names=if(family) FamilyPlay.labels.filterKeys { it in LearningPrefs.stage(prefs)!!.weights } else Lessons.skills
        card {
            for ((id,name) in names) {
                val key=LearningPrefs.skillKey(id)
                val on=id in enabled
                item(R.drawable.u_book,name,if(prefs.contains(key)) "手动" else "按龄",checked=on) {
                    set(key,!on)
                    panel.refreshSettings()
                }
            }
        }
        action("恢复当前课程按龄推荐") {
            val edit=prefs.edit()
            names.keys.forEach { edit.remove(LearningPrefs.skillKey(it)) }
            edit.apply()
            panel.refreshSettings()
        }
    }

    fun cache(body: LinearLayout) = with(body) {
        note("最多 100 MiB，空间不足先移除最久没用的学习语音。清理不会删除本地歌曲、常用应答或成长记录。再次联网朗读可能收费。")
        val content = line()
        put(content)
        val app = home.applicationContext
        fun update(clear: Boolean) {
            content.removeAllViews()
            content.note(if (clear) "正在清理…" else "正在读取…")
            thread(name = "bud-lesson-cache") {
                val size = runCatching {
                    val dir = app.cacheDir.absolutePath
                    if (clear) Mobile.clearLessonCache(dir)
                    Mobile.lessonCacheBytes(dir)
                }.getOrNull()
                home.runOnUiThread {
                    if (!content.isAttachedToWindow || !panel.isCurrent(Page.LESSON_CACHE)) return@runOnUiThread
                    content.removeAllViews()
                    if (size == null || size < 0) {
                        content.note("无法访问缓存，请重试")
                        content.action("重试") { update(false) }
                    } else {
                        content.card {
                            val used = if (size == 0L) "0" else if (size < 10486) "不足 0.01"
                                else String.format(Locale.ROOT, "%.2f", size / 1048576.0)
                            note("已用 $used MiB")
                            if (size > 0L) action("清理学习语音缓存") { update(true) }
                        }
                    }
                }
            }
        }
        update(false)
    }
}
