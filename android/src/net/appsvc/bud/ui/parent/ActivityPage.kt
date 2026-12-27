package net.appsvc.bud.ui.parent

import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import net.appsvc.bud.Home
import net.appsvc.bud.Session
import net.appsvc.bud.voice.ActivityDay

internal class ActivityPage(home: Home, private val session: Session) : ParentViews(home) {
    private val dates = RecordDates(home, false)
    private var serial = 0

    fun close() { serial++; dates.close() }

    fun render(body: LinearLayout) = with(body) {
        val content = line()
        dates.attach(body, null) { date, _ ->
            val ticket = ++serial
            content.removeAllViews()
            content.note("正在读取…")
            session.readActivity(date) { data ->
                if (ticket == serial && content.isAttachedToWindow) {
                    content.removeAllViews()
                    if (data == null) content.note("无法读取使用时长，请检查存储空间。")
                    else content.summary(data)
                }
            }
        }
        put(content)
    }

    private fun duration(ms: Long): String {
        val sec = ms / 1000
        return when {
            ms in 1L..999L -> "少于 1 秒"
            sec < 60 -> "${sec} 秒"
            sec < 3600 -> "${sec/60} 分 ${sec%60} 秒"
            else -> "${sec/3600} 小时 ${sec/60%60} 分"
        }
    }

    private fun LinearLayout.summary(data: ActivityDay) {
        card {
            note("当日累计使用")
            put(label(duration(data.hours.sum()), if (small) 22 else 26, green, true).apply { pad(4, 6) })
            for (i in listOf(1,0)) {
                val title = if (i==1) "音乐" else "儿歌"
                put(label("$title　${data.tracks[i]} 首 · ${data.plays[i]} 遍", bold = true).apply { pad(4, 6) })
            }
        }
        note("使用时段 · 每格一小时")
        card {
            val peak = data.hours.maxOrNull() ?: 0L
            if (peak == 0L) note("当天暂无使用时长")
            else {
                put(line(true).apply {
                    gravity = Gravity.BOTTOM
                    data.hours.forEachIndexed { i, ms ->
                        val height = if (ms == 0L) 2 else maxOf(5,(ms*72/peak).toInt())
                        val bar = View(home).apply {
                            background = shape(if (ms == 0L) 0xffe0e9e4.toInt() else green, 3)
                            contentDescription = "${i}时，${duration(ms)}"
                        }
                        addView(bar,LinearLayout.LayoutParams(0,dp(height),1f).apply {
                            setMargins(1,0,1,0)
                        })
                    }
                })
                put(line(true).apply {
                    for (hour in listOf("00","06","12","18")) put(label(hour,12,muted),0,weight=1f)
                })
                data.hours.forEachIndexed { i, ms ->
                    if (ms > 0) {
                        val hour = i.toString().padStart(2,'0')
                        put(label("$hour:00 – $hour:59　${duration(ms)}",font-1).apply { pad(4,4) })
                    }
                }
            }
        }
        note("播放、对话、陪我学和孩子操作后的浏览时间合并计算。浏览最多计到最后操作后 30 秒，暗屏即止。纯待机不计。")
        note("同一文件每天只算一首。成功开始播放计一遍，含陪我学儿歌。暂停续播不重计，重播另计。仅统计本机升级后的使用。")
    }
}
