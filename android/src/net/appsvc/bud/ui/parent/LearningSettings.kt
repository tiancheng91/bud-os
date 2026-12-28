package net.appsvc.bud.ui.parent

import android.widget.LinearLayout
import java.util.Locale
import kotlin.concurrent.thread
import mobile.Mobile
import net.appsvc.bud.Home
import net.appsvc.bud.R
import net.appsvc.bud.Session
import net.appsvc.bud.learning.FamilyPlay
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
        if (LearningPrefs.months(prefs) in 6..11) {
            val family = prefs.getBoolean(FamilyPlay.KEY,age != null)
            card {
                item(R.drawable.u_heart,"亲子听玩 · 6–11 个月",checked=family) {
                    set(FamilyPlay.KEY,!family)
                    panel.refreshSettings()
                }
                note("家长读一句，放下屏幕陪宝宝玩。每次最多一分钟，不连续播放，不用 AI 排课。")
                note("咿呀学语、认识世界、声音模仿分别控制回应、探索和节奏。推荐约 5∶3∶2。")
            }
        }
        note("常规陪我学 · 每次陪伴时长")
        card {
            gap(6)
            choices(duration.map { "$it 分钟" }, duration.indexOf(LearningPrefs.minutes(prefs))) {
                prefs.edit().putInt(LearningPrefs.MINUTES, duration[it]).apply()
                panel.refreshSettings()
            }
            gap(6)
            item(R.drawable.u_sun, "宝宝生日", if (age == null) "跟随「${Stage.read(prefs).title}」"
                else ChildAge.label(age)) { panel.show(Page.BIRTHDAY) }
            item(R.drawable.u_sparkles, "学习主题", topics[topic] ?: "自动挑选") { panel.show(Page.TOPICS) }
            item(R.drawable.u_book, "启蒙技能", "${s.childSkills.size} 项可用") {
                panel.show(Page.LESSONS)
            }
        }
        card {
            item(R.drawable.u_heart, "记录陪伴内容", checked = flag(LearningPrefs.MEMORY)) {
                set(LearningPrefs.MEMORY, !flag(LearningPrefs.MEMORY))
                panel.refreshSettings()
            }
            note("仅在本机保留近 30 天播完或共读的内容，帮助安排复习。关闭后停止记录和使用，旧记录可清空。")
            item(R.drawable.u_book, "成长记录", "最近学了什么") { panel.show(Page.GROWTH) }
        }
        note("语音与隐私")
        card {
            val ai = flag(LearningPrefs.AI)
            item(R.drawable.u_sparkles, "AI 编排陪伴", checked = ai) {
                if (!ai && ParentKey(home).fingerprint == null)
                    toast("请到「AI 语音与对话」先保存 DeepSeek 密钥")
                else {
                    set(LearningPrefs.AI, !ai)
                    panel.refreshSettings()
                }
            }
            note("点「陪我学」时请 DeepSeek 按年龄段、时长和候选内容安排一次，可能收费。断网时本机安排。")
            val voice = flag(LearningPrefs.VOICE)
            item(R.drawable.u_speaking, "允许学习语音合成", checked = voice) {
                if (!voice && ParentKey(home).fingerprint == null)
                    toast("请到「AI 语音与对话」先保存 DeepSeek 密钥")
                else {
                    set(LearningPrefs.VOICE, !voice)
                    panel.refreshSettings()
                }
            }
            note("缺少缓存时，允许把内置启蒙短句交给 DeepSeek 朗读，可能收费。不开启时显示亲子共读卡片，可手动标记已读。")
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

    fun skills(body: LinearLayout) = with(body) {
        val enabled = LearningPrefs.enabled(prefs)
        if (enabled.isEmpty()) note("请开启至少一项技能，或恢复按龄推荐。")
        note("仅用于「陪我学」。未手动调整的技能会随年龄变化，普通聊天技能在「陪伴与技能」设置。")
        card {
            for ((id, name) in Lessons.skills) {
                if (LearningPrefs.familyMode(prefs) && id !in FamilyPlay.weights) continue
                val key = LearningPrefs.skillKey(id)
                val icon = when (id) {
                    "nursery" -> R.drawable.u_music
                    "storybook", "vocabulary" -> R.drawable.u_book
                    "sounds", "babble" -> R.drawable.u_headphones
                    else -> R.drawable.u_mic
                }
                val on = id in enabled
                item(icon, name, if (prefs.contains(key)) "手动" else "按龄", checked = on) {
                    set(key, !on)
                    panel.refreshSettings()
                }
            }
        }
        note("早教儿歌取自本地曲库。启蒙故事是内置短故事，和「芽芽讲故事」分开设置。")
        action("恢复按龄推荐") {
            val edit = prefs.edit()
            Lessons.skills.keys.forEach { edit.remove(LearningPrefs.skillKey(it)) }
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
