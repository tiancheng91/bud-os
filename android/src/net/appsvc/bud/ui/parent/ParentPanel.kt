@file:Suppress("DEPRECATION")
package net.appsvc.bud.ui.parent

import net.appsvc.bud.voice.VoiceProfile
import net.appsvc.bud.voice.Stage
import net.appsvc.bud.Home
import net.appsvc.bud.R
import net.appsvc.bud.Session
import net.appsvc.bud.catalog.CatalogTags
import net.appsvc.bud.parent.ParentKey
import net.appsvc.bud.parent.ParentTransfer
import net.appsvc.bud.playback.storyClips
import net.appsvc.bud.power.BudAdmin

import android.Manifest
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager.LayoutParams.FLAG_SECURE
import android.view.inputmethod.InputMethodManager
import android.widget.*
import java.util.concurrent.Executors

/** Only a matching, short-lived system result may resume an authorized settings page. */
internal class ParentPanel(home: Home, private val s: Session, private val exit: () -> Unit) : ParentViews(home) {
    private enum class Page(val title: String) {
        REPLIES("常用应答"), SKILLS("陪伴与技能"), BIRTHDAY("宝宝生日"), REMINDERS("定时提醒"),
        MAIN("家长中心"), HELP("使用帮助"), POWER("唤醒与休眠"), VOLUME("播放音量"), VOICE("AI 语音与对话"), LIBRARY("曲库管理"),
        SCREEN("暗屏与锁屏"), TIMER("睡眠定时器"),
        THEME("首页与动效"), SYSTEM("安全与系统"), MINUTES("自定义休眠"),
        TAGS("修正曲目标签"), TRANSFER("Wi-Fi 传歌"), KEY("DeepSeek 密钥"), HISTORY("对话记录")
    }
    private val root = FrameLayout(home)
    private val handler = Handler(Looper.getMainLooper())
    private val timeout = Runnable { leave() }
    private val prefs = s.prefs
    private var page = Page.MAIN
    private var powerOrigin = Page.MAIN
    private var pin: ParentPin? = null
    private var authorized = false
    private var closed = false
    private var transfer: ParentTransfer? = null
    private var password: EditText? = null
    private var requestCode = -1
    private var deadline = 0L
    val waitingForSystem get() = authorized && !closed && requestCode >= 0 &&
        android.os.SystemClock.elapsedRealtime() < deadline

    private fun systemRequest(code: Int, launch: () -> Unit): Boolean {
        if (!authorized || closed || waitingForSystem) return false
        requestCode = code
        deadline = android.os.SystemClock.elapsedRealtime() + 60_000
        touch()
        return try { launch(); true } catch (_: Exception) { requestCode = -1; false }
    }

    fun systemReturned(code: Int): Boolean {
        if (code != requestCode || requestCode < 0) return false
        val valid = waitingForSystem
        requestCode = -1
        if (!valid) leave()
        else if (code == REQUEST_LOCK) {
            val enabled = adminActive()
            set("lockScreen", enabled)
            if (!enabled) toast("未启用锁屏，仍按系统设置熄屏")
        }
        return valid
    }

    fun refreshSettings() = show(page)
    private val secureBefore = home.window.attributes.flags and FLAG_SECURE != 0
    private var scroll: ScrollView? = null
    private val positions = mutableMapOf<Page, Int>()

    fun open(): View {
        s.parentPanelVisible(true)
        touch()
        showPin(false)
        return root
    }

    fun touch() {
        if (closed) return
        handler.removeCallbacks(timeout)
        handler.postDelayed(timeout, if (page == Page.TRANSFER) 300_000 else 60_000)
    }

    private fun leave() {
        if (!closed) {
            close()
            exit()
        }
    }

    fun close() {
        if (closed) return
        closed = true
        s.parentPanelVisible(false)
        requestCode = -1
        authorized = false
        handler.removeCallbacksAndMessages(null)
        reset()
    }

    private var replies: ReplySettings? = null
    private var volumes: ParentVolumes? = null
    fun refreshVolume() = volumes?.refresh()
    private fun reset() {
        replies?.close()
        replies=null
        volumes=null
        root.windowToken?.let { home.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(it, 0) }
        pin?.close()
        pin = null
        transfer?.close()
        transfer = null
        password?.text?.clear()
        password = null
        if (!secureBefore) home.window.clearFlags(FLAG_SECURE)
        scroll?.let { positions[page] = it.scrollY }
        scroll = null
        root.removeAllViews()
    }

    fun back() {
        if (!authorized) return leave()
        if (pin != null) return show(Page.SYSTEM)
        when (page) {
            Page.BIRTHDAY, Page.REMINDERS -> show(Page.SKILLS)
            Page.MAIN -> leave()
            Page.POWER -> show(powerOrigin)
            Page.MINUTES, Page.SCREEN, Page.TIMER -> show(Page.POWER)
            Page.REPLIES, Page.KEY, Page.HISTORY -> show(Page.VOICE)
            Page.TAGS, Page.TRANSFER -> show(Page.LIBRARY)
            else -> show(Page.MAIN)
        }
    }

    private fun showPin(change: Boolean) {
        if (closed || change && !authorized) return
        reset()
        val keypad = ParentPin(home, prefs, change, ::back) {
            authorized = true
            show(if (change) Page.SYSTEM else Page.MAIN)
        }
        pin = keypad
        root.addView(keypad.view())
    }

    private fun toast(text: String) = Toast.makeText(home, text, Toast.LENGTH_SHORT).show()

    private fun show(dest: Page) {
        if (!authorized || closed) return
        if (dest == Page.POWER && (page == Page.VOICE || page == Page.MAIN)) powerOrigin = page
        reset()
        page = dest
        touch()
        val panel = line().apply {
            setBackgroundColor(0xfff6f8f2.toInt())
            val side = dp(if (small) 48 else 58)
            put(line(true).apply {
                put(icon(R.drawable.u_left, ink).apply {
                    contentDescription = "返回"
                    pad(if (small) 12 else 16)
                    click(::back)
                }, side, side)
                put(label(page.title, font + 2, ink, true).apply {
                    gravity = Gravity.CENTER
                }, 0, WRAP_CONTENT, 1f)
                put(icon(R.drawable.u_shield).apply {
                    contentDescription = "锁定并返回首页"
                    pad(if (small) 13 else 18)
                    click(::leave)
                }, side, side)
            })
        }
        val body = line().apply {
            gravity = Gravity.TOP
            pad(margin, 2)
            when (page) {
                Page.MAIN -> overview()
                Page.REPLIES -> ReplySettings(home,s).also { replies=it }.render(this) { show(Page.REPLIES) }
                Page.SKILLS -> CompanionSettings(home,s) { show(page) }.show(this,
                    { show(Page.BIRTHDAY) }, { show(Page.REMINDERS) })
                Page.BIRTHDAY -> CompanionSettings(home,s) { show(page) }.birthday(this,::back)
                Page.REMINDERS -> CompanionSettings(home,s) { show(page) }.reminders(this) {
                    if (Build.VERSION.SDK_INT >= 31 && !systemRequest(46) {
                        home.startActivityForResult(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                            Uri.parse("package:${home.packageName}")),46)
                    }) toast("请在系统设置中允许闹钟和提醒")
                }
                Page.HELP -> ParentHelp(home, s).render(this)
                Page.POWER -> power()
                Page.SCREEN -> display()
                Page.TIMER -> timer()
                Page.VOLUME -> ParentVolumes(home,s).also { volumes=it }.render(this)
                Page.MINUTES -> minutes()
                Page.VOICE -> voice()
                Page.THEME -> theme()
                Page.SYSTEM -> systemSettings()
                Page.LIBRARY -> library()
                Page.TAGS -> tags()
                Page.TRANSFER -> transfer()
                Page.KEY -> key()
                Page.HISTORY -> history()
            }
            gap(16)
        }
        val scroller = ScrollView(home).apply {
            addView(body, MATCH_PARENT, WRAP_CONTENT)
        }
        panel.put(scroller, MATCH_PARENT, 0, 1f)
        scroll = scroller
        root.setBackgroundColor(0xfff6f8f2.toInt())
        root.addView(panel, FrameLayout.LayoutParams(minOf(dp(620), viewport.width),
            MATCH_PARENT, Gravity.CENTER_HORIZONTAL))
        val y = positions[dest] ?: 0
        if (y > 0) scroller.post { scroller.scrollTo(0, y) }
        if (!reducedMotion) {
            panel.alpha = .7f
            panel.animate().alpha(1f).setDuration(125).start()
        }
    }

    private fun flag(key: String) = prefs.getBoolean(key, false)
    private fun set(key: String, on: Boolean) = prefs.edit().putBoolean(key, on).apply()
    private val baby get() = prefs.getBoolean("baby", true)
    private val mode get() = if (baby) "宝宝听" else "自己选"


    private fun LinearLayout.overview() {
        if (!small) put(line(true).apply {
            background = shape(0xffdff2df.toInt())
            pad(16, 5)
            put(line().apply {
                put(label(mode, 18, bold = true))
                gap(4)
                put(label(sleepSummary, 14, muted))
            }, 0, WRAP_CONTENT, 1f)
            put(icon(R.drawable.art_bud, null), dp(72), dp(72))
            click { show(Page.THEME) }
        })
        card { item(R.drawable.u_book, "使用帮助", "看懂当前设置") { show(Page.HELP) } }
        note("日常使用")
        card {
            item(R.drawable.u_moon, "唤醒与休眠", sleepSummary) { show(Page.POWER) }
            item(R.drawable.u_headphones, "播放音量", "系统媒体") { show(Page.VOLUME) }
            item(R.drawable.u_book, "故事后提问", checked = flag("storyInteraction")) {
                val on = !flag("storyInteraction")
                set("storyInteraction", on)
                if (!on) s.continueStory()
                else toast("故事结束后等待 10 秒，无回应自动跳过")
                show(page)
            }
            item(R.drawable.u_sun, "陪伴与技能", "生日、提醒") { show(Page.SKILLS) }
            item(R.drawable.u_mic, "AI 语音与对话", if (flag("mic")) "唤醒开" else "唤醒关") { show(Page.VOICE) }
        }
        note("内容与设备")
        card {
            item(R.drawable.u_folder, "曲库管理", "导入与传歌") { show(Page.LIBRARY) }
            val network = home.getSystemService(ConnectivityManager::class.java)
            val wifi = network.activeNetwork?.let { network.getNetworkCapabilities(it) }
                ?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
            item(R.drawable.u_wifi, "Wi-Fi 设置", if (wifi) "已连接" else "未连接") {
                external(Settings.ACTION_WIFI_SETTINGS, Settings.ACTION_WIRELESS_SETTINGS)
            }
            item(R.drawable.u_palette, "首页与动效", mode) { show(Page.THEME) }
            item(R.drawable.u_lock, "安全与系统") { show(Page.SYSTEM) }
        }
        action("锁定并返回首页", onClick = ::leave)
    }

    private fun external(vararg actions: String) {
        for (action in actions) {
            if (systemRequest(43) { home.startActivityForResult(Intent(action), 43) }) return
        }
        toast("此设备未提供对应的系统设置")
    }

    private val sleepSummary get() = when {
        s.sleepRemainingMinutes > 0 -> "定时剩余 ${s.sleepRemainingMinutes} 分钟"
        flag("stayCharging") -> "电池供电时空闲 ${s.idleMinutes} 分钟"
        else -> "空闲 ${s.idleMinutes} 分钟"
    }

    private enum class Preset(val key: String, val title: String, val dim: Int, val follow: Int, val idle: Int) {
        ECO("eco", "节能", 15, 5, 10),
        NORMAL("normal", "日常陪伴", 30, 8, 15),
        ALWAYS("always", "常驻陪伴", 30, 10, 15)
    }

    private fun usePreset(preset: Preset) {
        // A preset never grants microphone, online, lock-screen or system audio access.
        prefs.edit().putString("powerMode", preset.key)
            .putInt("dimSeconds", preset.dim)
            .putInt("followSeconds", preset.follow)
            .putBoolean("screenMicOnly", preset == Preset.ECO)
            .putBoolean("buttonDuringPlayback", preset == Preset.ECO)
            .putBoolean("stayCharging", preset == Preset.ALWAYS)
            .apply()
        s.setIdleMinutes(preset.idle)
        policyChanged()
    }

    private fun policyChanged() {
        s.applyPowerPolicy()
        show(page)
    }

    private fun togglePolicy(key: String, value: Boolean = !flag(key)) {
        set(key, value)
        policyChanged()
    }

    private fun LinearLayout.power() {
        val preset = Preset.entries.firstOrNull { it.key == prefs.getString("powerMode", "normal") }
            ?: Preset.NORMAL
        val follow = prefs.getInt("followSeconds", 8)
        val dim = prefs.getInt("dimSeconds", 30)
        val mic = flag("mic")
        note("先选模式，再微调。切换模式会重设下方的唤醒和时间选项。")
        card {
            gap(8)
            choices(Preset.entries.map { it.title }, preset.ordinal) { usePreset(Preset.entries[it]) }
            note(when (preset) {
                Preset.ECO -> "默认减少动效，暗屏关麦，播放时用按键说话。"
                Preset.NORMAL -> "默认 30 秒暗屏，15 分钟无有效交互后休眠。"
                Preset.ALWAYS -> "默认充电时保持待机，拔电后恢复空闲休眠。"
            })
        }
        note("播放与休眠")
        card {
            item(R.drawable.u_moon, "睡眠定时器",
                if (s.sleepRemainingMinutes > 0) "剩余 ${s.sleepRemainingMinutes} 分钟" else "固定时间停播") {
                show(Page.TIMER)
            }
            item(R.drawable.u_sun, "暗屏与锁屏", "${dim} 秒") { show(Page.SCREEN) }
            item(R.drawable.u_home, "充电时保持待机", checked = flag("stayCharging")) {
                togglePolicy("stayCharging")
            }
        }
        card {
            put(label("空闲休眠　${s.idleMinutes} 分钟", bold = true).apply { pad(4, 12) })
            val minutes = listOf(5, 15, 30, 0)
            choices(listOf("5 分钟", "15 分钟", "30 分钟", "自定义"),
                minutes.indexOf(s.idleMinutes).let { if (it < 0) 3 else it }) { i ->
                if (minutes[i] == 0) show(Page.MINUTES) else {
                    s.setIdleMinutes(minutes[i])
                    show(page)
                }
            }
            note("有人操作会重新计时，自动换歌不会。到时停播并关麦，需按键或亮屏点按唤醒。")
        }
        note("唤醒与对话")
        card {
            microphoneSwitch()
            item(R.drawable.u_mic, "暗屏后仍可唤醒", checked = mic && !s.screenMicOnly, enabled = mic) {
                togglePolicy("screenMicOnly", !s.screenMicOnly)
            }
            item(R.drawable.u_headphones, "播放时仅按键唤醒", checked = flag("buttonDuringPlayback"), enabled = mic) {
                togglePolicy("buttonDuringPlayback")
            }
            val lights = prefs.getBoolean("wakeLights", true)
            item(R.drawable.u_sun, "唤醒时亮屏", checked = lights, enabled = mic && !s.screenMicOnly) {
                togglePolicy("wakeLights", !lights)
            }
            note("暗屏唤醒需持续使用麦克风。系统锁屏后，能否自动亮屏由设备决定。")
        }
        card {
            put(label("连续对话", bold = true).apply { pad(4, 12) })
            val seconds = listOf(0, 5, 8, 10)
            choices(listOf("关闭", "5 秒", "8 秒", "10 秒"), seconds.indexOf(follow)) {
                prefs.edit().putInt("followSeconds", seconds[it]).apply()
                policyChanged()
            }
            note("关闭后每次都要重新唤醒。开启后可直接接话，点歌最多等 5 秒，播放控制最多等 4 秒。超时请再说“你好芽芽”。周围有人说话时可能误收音。")
        }
    }

    private fun LinearLayout.timer() {
        val left = s.sleepRemainingMinutes
        note(if (left > 0) "距离休眠还剩约 $left 分钟" else "尚未定时")
        card {
            put(label(if (left > 0) "重新开始计时" else "多久后停止播放？", bold = true).apply { pad(4, 12) })
            val minutes = listOf(15, 30, 45, 60)
            choices(minutes.map { "$it 分钟" }, -1) {
                s.setSleepTimer(minutes[it])
                toast("${minutes[it]} 分钟后停播并休眠")
                show(page)
            }
            note("点选后立即计时，优先于空闲休眠和充电待机。期间操作不会延长时间。")
            item(R.drawable.u_mic, "定时期间关麦", checked = flag("timerMuteMic")) {
                togglePolicy("timerMuteMic")
            }
        }
        if (left > 0) action("取消定时器") {
            s.setSleepTimer(0)
            show(page)
        }
    }

    private val admin get() = ComponentName(home, BudAdmin::class.java)
    private fun adminActive() = runCatching {
        home.getSystemService(DevicePolicyManager::class.java)?.isAdminActive(admin) == true
    }.getOrDefault(false)

    private fun requestLock() {
        val enable = Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN)
            .putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, admin)
            .putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION,
                "仅用于空闲时锁屏。请在卸载前到系统安全设置中取消设备管理权限。")
        if (!systemRequest(REQUEST_LOCK) { home.startActivityForResult(enable, REQUEST_LOCK) })
            toast("此设备未提供锁屏授权，请使用系统熄屏设置")
    }

    private fun LinearLayout.display() {
        val active = adminActive()
        val enabled = active && flag("lockScreen")
        val timeout = Settings.System.getInt(home.contentResolver, Settings.System.SCREEN_OFF_TIMEOUT, 0) / 1000
        note("芽芽空闲多久后暗屏")
        card {
            val seconds = listOf(15, 30, 60, 120)
            gap(8)
            choices(seconds.map { "$it 秒" }, seconds.indexOf(prefs.getInt("dimSeconds", 30))) {
                prefs.edit().putInt("dimSeconds", seconds[it]).apply()
                policyChanged()
            }
            note("默认只调暗芽芽窗口，屏幕仍会耗电。建议同时把系统熄屏时间设为相同或更短。")
            item(R.drawable.u_sun, "系统熄屏时间", if (timeout > 0) "$timeout 秒" else "去设置") {
                external(Settings.ACTION_DISPLAY_SETTINGS)
            }
        }
        note("可选 · 到时锁定设备")
        card {
            note("需要系统设备管理权限。锁屏后可能需要手动解锁，卸载前请先取消此权限。")
            item(R.drawable.u_lock, "到时自动锁屏", checked = enabled) {
                if (active) togglePolicy("lockScreen", !enabled) else requestLock()
            }
            if (active) {
                item(R.drawable.u_shield, "管理锁屏权限", "系统安全设置") {
                    external(Settings.ACTION_SECURITY_SETTINGS, Settings.ACTION_SETTINGS)
                }
                note("关闭开关只停用自动锁屏。如需撤销权限，请在系统的「设备管理应用」中取消芽芽。")
            }
        }
    }

    private fun LinearLayout.minutes() {
        val input = field("空闲休眠（1 至 120 分钟）", s.idleMinutes.toString(), 3)
        input.inputType = InputType.TYPE_CLASS_NUMBER
        input.selectAll()
        action("保存", true) {
            val minutes = input.text.toString().toIntOrNull()
            if (minutes == null || minutes !in 1..120) toast("请输入 1 至 120 分钟")
            else { s.setIdleMinutes(minutes); back() }
        }
        action("恢复默认 ${s.device.idleMinutes} 分钟") { s.setIdleMinutes(s.device.idleMinutes); back() }
    }

    private fun LinearLayout.microphoneSwitch() {
        val enabled = flag("mic")
        item(R.drawable.u_mic, "本地语音唤醒", checked = enabled) {
            if (!enabled && home.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                if (!systemRequest(42) { home.requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 42) })
                    toast("无法请求麦克风权限")
            } else {
                set("mic", !enabled)
                s.microphone(!enabled)
                policyChanged()
            }
        }
    }

    private fun LinearLayout.history() {
        home.window.addFlags(FLAG_SECURE)
        val log=s.conversations
        card {
            item(R.drawable.u_book, "保存对话文字", checked=log.enabled) {
                log.enable(!log.enabled)
                show(Page.HISTORY)
            }
        }
        note("仅在本机加密保留最近 50 轮。只存识别文字、回答或操作结果，不保存录音。关闭后停止新增，已保存的记录可手动清空。")
        val entries=line()
        put(entries)
        entries.note("正在读取…")
        log.recent { turns ->
            if(closed || !authorized || page!=Page.HISTORY || !entries.isAttachedToWindow)return@recent
            entries.removeAllViews()
            if(turns==null || log.failed)entries.note("部分记录未能保存或读取，请检查设备存储和安全设置。")
            if(turns!=null && turns.isEmpty())entries.note("还没有对话记录")
            if(turns==null || turns.isNotEmpty()){
                val clear=line()
                entries.put(clear)
                clear.action("清空记录"){
                    clear.removeAllViews()
                    clear.note("清空后无法恢复。")
                    clear.action("确认清空"){
                        clear.removeAllViews()
                        log.clear { ok ->
                            if(!closed && authorized && page==Page.HISTORY){
                                if(!ok)toast("清空失败，请重试")
                                show(page)
                            }
                        }
                    }
                    clear.action("取消"){ show(page) }
                }
            }
            val format=java.text.SimpleDateFormat("MM月dd日 HH:mm",java.util.Locale.CHINA)
            turns?.forEach { turn ->
                entries.card {
                    note(format.format(java.util.Date(turn.at)))
                    put(label(turn.question,bold=true).apply{pad(5,4)})
                    put(label("芽芽  "+turn.response,font-1,green).apply{pad(5,10)})
                }
            }
        }
    }

    private fun LinearLayout.voice() {
        val stage = Stage.read(prefs)
        note("陪伴阶段 · 不会自动开麦或联网")
        card {
            gap(8)
            choices(Stage.entries.map { it.title }, stage.ordinal) { index ->
                prefs.edit().putString(Stage.KEY,Stage.entries[index].id).apply()
                s.resetVoice()
                show(page)
            }
            note(stage.hint)
        }
        note("设置期间暂停唤醒，退出后恢复。")
        card {
            microphoneSwitch()
            item(R.drawable.u_moon, "唤醒与休眠", "调整接话时间") { show(Page.POWER) }
        }
        note("本地唤醒只在设备上听“你好芽芽”。语音点歌和问答还需联网。")
        note("在线对话 · DeepSeek")
        val saved = ParentKey(home).fingerprint != null
        card {
            item(R.drawable.u_key, "DeepSeek 密钥", if (saved) "已保存" else "未设置") {
                show(Page.KEY)
            }
            item(R.drawable.u_headphones,"常用应答",if (prefs.getBoolean(VoiceProfile.CHEERFUL,true)) "欢快" else "轻柔") {
                show(Page.REPLIES)
            }
            val online = flag(VoiceProfile.ONLINE)
            item(R.drawable.u_mic, "允许在线对话", checked = online) {
                if (!online && !saved) toast("请先保存 DeepSeek 密钥")
                else {
                    set(VoiceProfile.ONLINE, !online)
                    s.resetVoice()
                    show(page)
                }
            }
            note("开启后，有效语音会发给 DeepSeek 识别、回答和朗读。长对话会在后台生成摘要，可能产生费用。")
        }
        card {
            item(R.drawable.u_book, "允许云故事", checked = flag(VoiceProfile.CLOUD)) {
                if (!flag(VoiceProfile.CLOUD) && !saved) toast("请先保存 DeepSeek 密钥")
                else {
                    set(VoiceProfile.CLOUD, !flag(VoiceProfile.CLOUD))
                    s.resetVoice()
                    show(page)
                }
            }
            note("在「故事」选主题，DeepSeek 会现编并朗读一篇，可能收费。不需要开麦。内容由 AI 生成，建议家长陪听。")
        }
        card {
            item(R.drawable.u_book, "对话记录", if (s.conversations.enabled) "保存中" else "未开启") {
                show(Page.HISTORY)
            }
        }
    }

    private fun LinearLayout.theme() {
        note("选择首页")
        card {
            item(R.drawable.u_headphones, "宝宝听", if (baby) "已选" else "一键续播") {
                set("baby", true)
                show(page)
            }
            item(R.drawable.u_music, "自己选", if (!baby) "已选" else "看图选择") {
                set("baby", false)
                show(page)
            }
        }
        note("「宝宝听」点芽芽只会打招呼。「自己选」显示三张手绘卡，开启在线语音后，首页和播放页都能点芽芽说话。两种首页共用曲库、收藏和进度。")
        card {
            val eco = prefs.getString("powerMode", "normal") == "eco"
            item(R.drawable.u_sun, "减少动效", if (eco) "节能模式" else "",
                checked = eco || flag("reduceMotion"), enabled = !eco) {
                set("reduceMotion", !flag("reduceMotion"))
                show(page)
            }
        }
    }

    private fun LinearLayout.systemSettings() {
        note("家长权限")
        card {
            item(R.drawable.u_lock, "更改家长密码") { showPin(true) }
            item(R.drawable.u_home, "系统默认桌面") { external(Settings.ACTION_HOME_SETTINGS) }
        }
        note("当前设备配置 · ${s.device.id}。家长密码仅保护芽芽内的管理功能。离开应用后自动上锁。")
        action("结束会话并休眠", true) {
            leave()
            s.sleep()
        }
    }

    private fun LinearLayout.library() {
        note("本地曲库 · 共 ${s.songs.size} 首")
        card {
            item(R.drawable.u_folder, "授权芽芽总目录") { directory(9) }
            item(R.drawable.u_upload, "Wi-Fi 传歌") {
                val tree = prefs.getString("root", null)
                if (tree == null) toast("请先授权芽芽总目录")
                else if (home.contentResolver.persistedUriPermissions.none { it.uri.toString() == tree && it.isWritePermission })
                    toast("请重新授权可写目录")
                else show(Page.TRANSFER)
            }
            item(R.drawable.u_list, "重扫曲库") {
                val rootUri = prefs.getString("root", null)
                if (rootUri != null) s.scan(Uri.parse(rootUri), -1)
                else for (i in 0..2) prefs.getString("dir$i", null)?.let { s.scan(Uri.parse(it), i) }
                toast(if (s.status == "正在扫描…") s.status else "请先授权音频目录")
            }
            item(R.drawable.u_settings, "修正当前曲目标签") {
                if (s.selected == null) toast("请先选择一首音频") else show(Page.TAGS)
            }
        }
        note("也可按分类单独授权。切换到单独授权会停用总目录传歌。")
        card {
            listOf("儿歌", "音乐", "故事").forEachIndexed { index, title ->
                item(R.drawable.u_music, "添加$title") { directory(index) }
            }
        }
    }

    private fun directory(index: Int) {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        if (index == 9) intent.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        if (!systemRequest(10 + index) { home.startActivityForResult(intent, 10 + index) })
            toast("系统没有目录选择器")
    }

    private fun LinearLayout.tags() {
        val song = s.selected ?: return
        note(song.title)
        val names = listOf("专辑", "歌手", "风格", "语言", "类型", "人声", "节奏", "场景")
        val values = listOf(song.album, song.artist, song.genre, song.language, song.contentType, song.vocal, song.tempo, song.scene)
        val fields = names.mapIndexed { i, name -> field(name, values[i]) }
        val question = if (song.category == 2) {
            note("故事结束提问")
            val options = listOf("自动选择") + storyClips.keys
            Spinner(home).also {
                it.adapter = ArrayAdapter(home, android.R.layout.simple_spinner_dropdown_item, options)
                if (song.customQuestion) it.setSelection(options.indexOf(song.question).coerceAtLeast(0))
                put(it)
            }
        } else null
        action("保存", true) {
            val v = fields.map { it.text.toString().trim() }
            s.correct(song, CatalogTags(album = v[0], artist = v[1], genre = v[2], language = v[3],
                contentType = v[4], vocal = v[5], tempo = v[6], scene = v[7],
                question = question?.takeIf { it.selectedItemPosition > 0 }?.selectedItem?.toString().orEmpty()))
            back()
        }
        action("重置标签") { s.correct(song, CatalogTags()); back() }
    }

    private fun LinearLayout.transfer() {
        val uri = prefs.getString("root", null) ?: return
        val view = TransferCard(home, this, ::back) { show(Page.TRANSFER) }
        transfer = ParentTransfer(home, s, Uri.parse(uri)).also { it.open(view::render) }
    }

    private fun LinearLayout.key() {
        home.window.addFlags(FLAG_SECURE)
        val key = ParentKey(home.applicationContext)
        note(key.fingerprint?.let { "已保存 · 指纹 $it" } ?: "尚未设置")
        note("密钥只加密保存在本机。更新后需重新开启在线对话或云故事。")
        val input = field("输入新密钥", limit = 1025).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            if (Build.VERSION.SDK_INT >= 26) importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
        }
        password = input
        fun update(bytes: ByteArray?) {
            input.text.clear()
            set(VoiceProfile.ONLINE, false)
            set(VoiceProfile.CLOUD, false)
            s.resetVoice()
            keyWorker.execute {
                val message = try {
                    if (bytes == null) { key.clear(); "已清除本机密钥" }
                    else { key.replace(bytes); "已保存，可在常用应答中提前生成和试听" }
                } catch (_: IllegalArgumentException) { "密钥长度或格式不正确" }
                catch (_: Exception) { "密钥操作失败，请检查设备密钥库" }
                finally { bytes?.fill(0) }
                home.runOnUiThread {
                    if (!closed && password === input) {
                        toast(message)
                        show(Page.KEY)
                    }
                }
            }
        }
        action("保存", true) { update(input.text.toString().trim().toByteArray()) }
        if (key.fingerprint != null) action("清除本机密钥") { update(null) }
    }

    private companion object {
        const val REQUEST_LOCK = 44
        val keyWorker = Executors.newSingleThreadExecutor()
    }
}
