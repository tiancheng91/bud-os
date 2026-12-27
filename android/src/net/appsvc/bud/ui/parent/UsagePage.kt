package net.appsvc.bud.ui.parent

import android.widget.LinearLayout
import net.appsvc.bud.Home
import net.appsvc.bud.voice.Usage
import net.appsvc.bud.voice.UsageLog

internal class UsagePage(home: Home) : ParentViews(home) {
    fun render(body: LinearLayout) = with(body) {
        val content = line()
        put(content)
        content.note("正在读取本机用量…")
        UsageLog.get(home).recent { days ->
            if (!content.isAttachedToWindow) return@recent
            content.removeAllViews()
            if (days == null) content.note("无法读取本机用量，请检查存储空间。")
            else content.show(days, 0)
        }
    }

    private fun LinearLayout.show(days: List<Pair<String, Usage>>, index: Int) {
        removeAllViews()
        val (date, data) = days[index]
        card {
            gap(8)
            put(line(true).apply {
                fun nav(title: String, target: Int) {
                    val enabled = target in days.indices && target != index
                    put(label(title, font - 1, if (enabled) green else muted, true).apply {
                        gravity = android.view.Gravity.CENTER
                        minHeight = dp(48)
                        if (enabled) click { this@show.show(days, target) }
                        else alpha = .55f
                    }, 0, weight = 1f)
                }
                nav("前一天", index + 1)
                nav("今天", 0)
                nav("后一天", index - 1)
            })
            note("$date  ·  本机估算费用")
            put(label(data.estimate(), if (small) 18 else 22, green, true).apply { pad(5, 6) })
            put(label("对话 ${data.turns} 轮    讲故事 ${data.stories} 篇", bold = true).apply { pad(5, 10) })
            if (data.missing > 0) note("有 ${data.missing} 次模型请求未返回用量，估价不含这些请求。")
        }
        card {
            note("语音生成    ${data.characters} 个计费字符")
            note("语音识别音频    ${data.audioLabel}")
            note("识别计费估算    ${data.seconds} 秒")
            if (data.priorSeconds > 0) note("含旧版累计的 ${data.priorSeconds} 个计费秒，旧版未记录音频原始时长。")
            note("模型输入    ${data.input} tokens")
            note("未命中 ${data.uncached}　缓存命中 ${data.cached}")
            if (data.input > 0) note("命中率 ${data.cached * 100 / data.input}% · 命中部分按较低单价计费，已包含在输入中。")
            note("模型输出    ${data.output} tokens")
        }
        note("识别音频按成功返回的请求累计，计费按每次向上取整到秒。等待唤醒和本地检测不计入。")
        note("仅统计本机最近 30 天，从升级后开始。每条有效语音算一轮，故事开始出声算一篇。缓存应答不重复计费。只存每日合计，不保存对话内容。")
        note("按 DeepSeek 2026-12-26 语音折扣价和 Flash 闲时至高峰价估算。汉字按两个计费字符算。中断或用量缺失可能有差异，实际扣费以平台账单为准。")
    }
}
