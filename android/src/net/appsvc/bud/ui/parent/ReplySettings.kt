package net.appsvc.bud.ui.parent

import android.os.SystemClock
import android.widget.LinearLayout
import android.widget.TextView
import mobile.Mobile
import mobile.ReplyBank
import net.appsvc.bud.Home
import net.appsvc.bud.R
import net.appsvc.bud.Session
import net.appsvc.bud.parent.ParentKey
import net.appsvc.bud.voice.UsageLog
import net.appsvc.bud.voice.VoiceOutput
import net.appsvc.bud.voice.VoiceProfile
import java.util.concurrent.Executors

/** Parent-only, single-flight preparation and preview. Opening the page never synthesizes. */
internal class ReplySettings(home: Home, private val session: Session) : ParentViews(home) {
    private val cheerful = session.prefs.getBoolean(VoiceProfile.CHEERFUL,true)
    private val key = ParentKey(home)
    private val output = VoiceOutput()
    private val worker = Executors.newSingleThreadExecutor()
    private val count = Mobile.replyCount()
    private val cached = BooleanArray(count)
    private val status = label("正在检查缓存…",font - 1,muted)
    private lateinit var list: LinearLayout
    private lateinit var prepare: TextView
    private var busy = true
    @Volatile private var closed = false
    @Volatile private var bank: ReplyBank? = null

    fun render(body: LinearLayout, refresh: () -> Unit) = with(body) {
        note("应答语气")
        card {
            gap(8)
            choices(listOf("欢快","轻柔"),if (cheerful) 0 else 1) { choice ->
                if ((choice == 0) != cheerful) {
                    session.prefs.edit().putBoolean(VoiceProfile.CHEERFUL,choice == 0).apply()
                    session.resetVoice()
                    refresh()
                }
            }
            note("唤醒和点播轮换着说，不连续重复。切歌和暂停不出声。调音量会实时播报百分比，不缓存。")
        }
        note("首次生成使用 DeepSeek 海星音色，按文字计费。只发送下面的固定短句，不会开麦。已缓存的可离线试听。")
        prepare = label("生成缺少的应答",font,0xffffffff.toInt(),true).apply {
            gravity = android.view.Gravity.CENTER
            minHeight = dp(48)
            background = shape(green,24)
            click { start(null) }
        }
        put(prepare)
        put(status.apply { pad(6,10) })
        list = line()
        put(list)
        drawRows()
        if (key.fingerprint == null) {
            status.text = "请先在 AI 语音与对话里保存密钥。"
            return@with
        }
        worker.execute {
            val opened = runCatching {
                val profile = home.assets.open("deepseek.json").bufferedReader().use { it.readText() }
                key.withKey { Mobile.openReplies(profile,it,home.cacheDir.absolutePath,cheerful) }
            }.getOrNull()
            bank = opened
            if (closed) { opened?.close(); return@execute }
            if (opened != null) for (i in cached.indices) cached[i] = opened.cached(i)
            finish(if (opened == null) "无法读取密钥，请返回检查。" else "")
        }
    }

    private fun drawRows() {
        prepare.isEnabled = !busy && bank != null && !cached.all { it }
        prepare.alpha = if (prepare.isEnabled) 1f else .48f
        list.removeAllViews()
        val sections = listOf("唤醒" to 0..2, "开始播放" to 3..4, "播放提示" to 5..8, "定时提醒" to (9 until count))
        for ((title,indices) in sections) {
            list.note(title)
            list.card {
                for (i in indices) item(R.drawable.u_headphones,Mobile.replyText(i,cheerful),
                    if (cached[i]) "试听" else "生成并试听", enabled = !busy && bank != null) { start(i) }
            }
        }
    }

    private fun finish(message: String) = home.runOnUiThread {
        if (!closed) {
            busy = false
            val n = cached.count { it }
            status.text = message.ifEmpty { "已缓存 $n / $count 句" }
            prepare.text = if (n == count) "已全部生成" else "生成缺少的 ${count-n} 句"
            drawRows()
        }
    }

    private fun start(index: Int?) {
        if (session.restricted) { toast("休息时间暂停生成与试听"); return }
        val source = bank ?: return
        if (busy || closed) return
        busy = true
        drawRows()
        status.text = if (index == null) "正在生成…" else "准备试听…"
        worker.execute {
            val result = runCatching {
                if (index == null) {
                    for (i in cached.indices) {
                        if (closed) return@execute
                        if (cached[i]) continue
                        home.runOnUiThread { if (!closed) status.text = "生成中 · ${i+1} / $count" }
                        source.prepareMetered(i, UsageLog.get(home))
                        cached[i] = true
                    }
                } else {
                    val pcm = source.prepareMetered(index, UsageLog.get(home))
                    cached[index] = true
                    if (closed) return@execute
                    home.runOnUiThread {
                        if (!closed) {
                            session.previewReply(true)
                            status.text = "试听中 · " + Mobile.replyText(index,cheerful)
                        }
                    }
                    try {
                        output.start(1,1f)
                        if (cheerful && (index <= 4 || index >= 9)) output.brighten(1)
                        if (!closed) output.write(1,pcm)
                        SystemClock.sleep(output.finish(1).coerceIn(0,1500))
                    } finally {
                        output.stop()
                        home.runOnUiThread { if (!closed) session.previewReply(false) }
                    }
                }
            }
            finish(if (result.isFailure) "未完成，请检查网络、密钥和设备空间。已生成的会保留。" else "")
        }
    }

    fun close() {
        closed = true
        output.stop()
        bank?.close()
        bank = null
        worker.shutdownNow()
        session.previewReply(false)
    }
}
