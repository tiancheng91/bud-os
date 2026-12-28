package net.appsvc.bud.ui.parent

import android.view.WindowManager.LayoutParams.FLAG_SECURE
import android.widget.LinearLayout
import net.appsvc.bud.Home
import net.appsvc.bud.learning.FamilyPlay
import net.appsvc.bud.learning.GrowthLog
import net.appsvc.bud.learning.LearningPrefs
import net.appsvc.bud.learning.Lessons
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

internal class GrowthPage(home: Home, private val panel: ParentPanel) : ParentViews(home) {
    private val log = GrowthLog.get(home)

    fun render(body: LinearLayout) = with(body) {
        home.window.addFlags(FLAG_SECURE)
        if (!flag(LearningPrefs.MEMORY)) note("已停止记录。下方只显示原有内容。")
        val content = line()
        put(content)
        content.note("正在读取…")
        log.overview { report ->
            if (!content.isAttachedToWindow) return@overview
            content.removeAllViews()
            if (report == null) {
                content.note("无法读取成长记录，请检查存储空间。")
                content.action("重试", onClick = panel::refreshSettings)
            } else if (report.entries.isEmpty()) content.note("还没有成长记录")
            else {
                val groups = report.entries.groupBy { it.day }.entries.toList()
                val date = SimpleDateFormat("M 月 d 日", Locale.CHINA).apply {
                    timeZone = TimeZone.getTimeZone("UTC")
                }
                content.note("近 30 天 · 共陪伴 ${groups.size} 天。这里只记录播完和共读的内容，不判断宝宝学会了什么。")
                val day = line()
                content.put(day)
                fun show(i: Int): LinearLayout = day.apply {
                    removeAllViews()
                    val (stamp, rows) = groups[i]
                    val title = when (report.today - stamp) {
                        0L -> "今天"
                        1L -> "昨天"
                        else -> date.format(Date(stamp * 86_400_000L))
                    }
                    put(label("$title · ${rows.sumOf { it.count }} 次", font + 2, green, true).apply { pad(5, 10) })
                    if (groups.size > 1) put(line().apply {
                        if (i < groups.lastIndex) action("更早") { show(i + 1) }
                        if (i > 0) action("往后看") { show(i - 1) }
                    })
                    for ((topic, items) in rows.groupBy { it.topic }) card {
                        val group = if (topic=="family") "分龄陪我学" else Lessons.topics[topic] ?: "本地儿歌"
                        put(label(group, font + 1, green, true).apply { pad(5, 8) })
                        for (entry in items) {
                            val source = if (entry.read) "共读" else "播完"
                            val skill = if (topic=="family") FamilyPlay.labels[entry.skill] else Lessons.skills[entry.skill]
                            note("${skill ?: "亲子活动"} · $source ${entry.count} 次\n${entry.line}")
                        }
                    }
                }
                show(0)
                val controls = line()
                content.put(controls)
                controls.action("清空成长记录") {
                    controls.removeAllViews()
                    controls.note("清空后，芽芽会重新挑选复习内容。")
                    controls.action("确认清空") {
                        controls.removeAllViews()
                        log.clear { ok ->
                            if (panel.isCurrent(ParentPanel.Page.GROWTH)) {
                                if (!ok) toast("未能清空，请重试")
                                panel.refreshSettings()
                            }
                        }
                    }
                    controls.action("取消", onClick = panel::refreshSettings)
                }
            }
        }
    }
}
