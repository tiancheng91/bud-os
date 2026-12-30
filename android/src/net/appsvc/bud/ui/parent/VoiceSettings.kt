package net.appsvc.bud.ui.parent

import android.os.Build
import android.text.InputType
import android.view.View
import android.view.WindowManager.LayoutParams.FLAG_SECURE
import android.widget.EditText
import android.widget.LinearLayout
import java.util.concurrent.Executors
import net.appsvc.bud.Home
import net.appsvc.bud.R
import net.appsvc.bud.Session
import net.appsvc.bud.learning.LearningPrefs
import net.appsvc.bud.parent.ParentKey
import net.appsvc.bud.ui.parent.ParentPanel.Page
import net.appsvc.bud.voice.Stage
import net.appsvc.bud.voice.VoiceProfile

internal class VoiceSettings(
    home: Home,
    private val s: Session,
    private val panel: ParentPanel
) : ParentViews(home) {
    private val prefs = s.prefs

    private var password: EditText? = null

    private val dates = RecordDates(home,true)
    private var request = 0

    private var setup: WifiKeyPage? = null
    val configuring get() = setup != null

    fun clearInput() {
        setup?.close()
        setup = null
        dates.close()
        request++
        password?.text?.clear()
        password = null
    }

    fun history(body: LinearLayout, initial: Long?) = with(body) {
        home.window.addFlags(FLAG_SECURE)
        val log = s.conversations
        card {
            item(R.drawable.u_book, "保存对话文字", checked = log.enabled, readBack = { log.enabled }) {
                log.enable(!log.enabled)
            }
        }
        note("本机加密保留近 30 天的提问、最终回答或操作结果。无录音、提示词或模型上下文。关闭后停止新增，旧记录仍按期清理。")
        val entries = line()
        val clear = line()
        val cursors = mutableListOf(0L)
        fun load(date: String) {
            val token = ++request
            entries.removeAllViews()
            entries.note("正在读取…")
            log.page(date,cursors.last()) { page ->
                if (token != request || !panel.isCurrent(Page.HISTORY) || !entries.isAttachedToWindow) return@page
                entries.removeAllViews()
                if (page == null || log.failed) entries.note("部分记录未能保存或读取，请检查设备存储和安全设置。")
                if (page == null) return@page
                if (page.turns.isEmpty()) entries.note("还没有对话记录")
                if (cursors.size > 1) entries.action("上一页") {
                    cursors.removeAt(cursors.lastIndex)
                    load(date)
                }
                val time = java.text.SimpleDateFormat("HH:mm", java.util.Locale.CHINA)
                page.turns.forEach { turn ->
                    entries.card {
                        note(time.format(java.util.Date(turn.at)))
                        put(label(turn.question, bold = true).apply { pad(5, 4) })
                        put(label("芽芽  " + turn.response, font - 1, green).apply { pad(5, 10) })
                    }
                }
                if (page.next > 0) entries.action("下一页") {
                    cursors.add(page.next)
                    load(date)
                }
            }
        }
        dates.attach(body,initial) { date, _ ->
            cursors.clear()
            cursors.add(0L)
            load(date)
        }
        put(entries)
        put(clear)
        clear.action("清空记录") {
            clear.removeAllViews()
            clear.note("清空所有日期的问答后无法恢复。每日用量不受影响。")
            clear.action("确认清空") {
                clear.removeAllViews()
                log.clear { ok ->
                    if (panel.isCurrent(Page.HISTORY) && entries.isAttachedToWindow) {
                        if (!ok) toast("清空失败，请重试")
                        panel.refreshSettings()
                    }
                }
            }
            clear.action("取消") { panel.refreshSettings() }
        }
    }

    fun render(body: LinearLayout) = with(body) {
        val stage = Stage.read(prefs)
        note("陪伴阶段 · 不会自动开麦或联网")
        card {
            gap(8)
            choices(Stage.entries.map { it.title }, stage.ordinal) { index ->
                prefs.edit().putString(Stage.KEY, Stage.entries[index].id).apply()
                s.resetVoice()
                panel.refreshSettings()
            }
            note(stage.hint)
        }
        note("设置期间暂停唤醒，退出后恢复。")
        card {
            panel.microphoneSwitch(this)
            item(R.drawable.u_moon, "唤醒与休眠", "调整接话时间") { panel.show(Page.POWER) }
        }
        note("本地唤醒只在设备上听“你好芽芽”。语音点歌和问答还需联网。")
        note("在线对话 · DeepSeek")
        val saved = ParentKey(home).fingerprint != null
        card {
            item(R.drawable.u_key, "DeepSeek 密钥", if (saved) "已保存" else "未设置") {
                panel.show(Page.KEY)
            }
            item(R.drawable.u_headphones, "常用应答", if (prefs.getBoolean(VoiceProfile.CHEERFUL, true)) "欢快" else "轻柔") {
                panel.show(Page.REPLIES)
            }
            val online = flag(VoiceProfile.ONLINE)
            item(R.drawable.u_mic, "允许在线对话", checked = online, readBack = { flag(VoiceProfile.ONLINE) }) {
                val current = flag(VoiceProfile.ONLINE)
                if (!current && !saved) toast("请先保存 DeepSeek 密钥")
                else {
                    set(VoiceProfile.ONLINE, !current)
                    s.resetVoice()
                }
            }
            note("需先保存密钥。开启后，有效语音会发给 DeepSeek 识别、回答和朗读，可能产生费用。")
        }
        note("对话上下文")
        card {
            val mode = VoiceProfile.mode(prefs)
            gap(8)
            choices(listOf("关闭", "自动"), VoiceProfile.modes.indexOf(mode)) {
                prefs.edit().putString(VoiceProfile.CONTEXT, VoiceProfile.modes[it]).apply()
                s.resetVoice()
                panel.refreshSettings()
            }
            note(if (mode == "off") "每次只发当前问题和必要规则。追问时请把话题说完整。"
                else "聊满 32 轮保留最近 8 轮，内容过长时提前精简。间隔 10 分钟重新开始，不请求摘要。")
            note("切换会清空当前上下文。下方的对话记录仅存本机，不会发给模型。")
        }
        card {
            item(R.drawable.u_book, "对话记录", if (s.conversations.enabled) "保存中" else "未开启") {
                panel.show(Page.HISTORY)
            }
        }
    }

    fun key(body: LinearLayout) = with(body) {
        home.window.addFlags(FLAG_SECURE)
        val key = ParentKey(home.applicationContext)
        note(key.fingerprint?.let { "已保存 · 指纹 $it" } ?: "尚未设置")
        note("密钥只加密保存在本机。保存后请确认在线对话开关。讲故事、AI 编排和学习语音合成需重新授权。")
        val input = field("输入新密钥", limit = 1025).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            if (Build.VERSION.SDK_INT >= 26) importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
        }
        password = input
        fun update(bytes: ByteArray?) {
            input.text.clear()
            if (s.device.id != "d10") set(VoiceProfile.ONLINE, false)
            set(VoiceProfile.CLOUD, false)
            s.mediaChanged()
            set(LearningPrefs.VOICE, false)
            set(LearningPrefs.AI, false)
            s.resetVoice()
            keyWorker.execute {
                val message = try {
                    if (bytes == null) { key.clear(); "已清除本机密钥" }
                    else { key.replace(bytes); "已保存，可在常用应答中提前生成和试听" }
                } catch (_: IllegalArgumentException) { "密钥长度或格式不正确" }
                catch (_: Exception) { "密钥操作失败，请检查设备密钥库" }
                finally { bytes?.fill(0) }
                home.runOnUiThread {
                    if (panel.isCurrent(Page.KEY) && password === input) {
                        toast(message)
                        panel.show(Page.KEY)
                    }
                }
            }
        }
        action("Wi-Fi 配置密钥", true) {
            input.text.clear()
            input.clearFocus()
            home.getSystemService(android.view.inputmethod.InputMethodManager::class.java)
                .hideSoftInputFromWindow(body.windowToken, 0)
            val page = WifiKeyPage(home, s, panel)
            setup = page
            panel.touch()
            page.start(body, ::update)
        }
        action("保存") { update(input.text.toString().trim().toByteArray()) }
        if (key.fingerprint != null) action("清除本机密钥") { update(null) }
    }

    private companion object {
        val keyWorker = Executors.newSingleThreadExecutor()
    }
}
