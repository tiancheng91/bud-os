@file:Suppress("DEPRECATION")
package net.appsvc.bud.ui.parent

import net.appsvc.bud.voice.VoiceProfile
import net.appsvc.bud.Home
import net.appsvc.bud.R
import net.appsvc.bud.Session
import net.appsvc.bud.catalog.CatalogTags
import net.appsvc.bud.parent.Credential
import net.appsvc.bud.parent.ParentKey
import net.appsvc.bud.parent.ParentTransfer
import net.appsvc.bud.playback.storyClips

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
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
        MAIN("家长中心"), PLAYBACK("播放与休眠"), VOICE("语音与对话"), LIBRARY("曲库管理"),
        THEME("首页与动效"), SYSTEM("安全与系统"), MINUTES("自定义休眠"),
        TAGS("修正曲目标签"), TRANSFER("Wi-Fi 传歌"), KEY("密钥")
    }
    private val root = FrameLayout(home)
    private val handler = Handler(Looper.getMainLooper())
    private val timeout = Runnable { leave() }
    private val prefs = s.prefs
    private var page = Page.MAIN
    private var pin: ParentPin? = null
    private var authorized = false
    private var closed = false
    private var transfer: ParentTransfer? = null
    private var password: EditText? = null
    private var credential = Credential.DEEPSEEK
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
        return valid
    }

    fun refreshSettings() = show(page)
    private val secureBefore = home.window.attributes.flags and FLAG_SECURE != 0
    private var scroll: ScrollView? = null
    private val positions = mutableMapOf<Page, Int>()

    fun open(): View {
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
        closed = true
        requestCode = -1
        authorized = false
        handler.removeCallbacksAndMessages(null)
        reset()
    }

    private fun reset() {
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
            Page.MAIN -> leave()
            Page.MINUTES -> show(Page.PLAYBACK)
            Page.KEY -> show(Page.VOICE)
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
                put(label(if (page == Page.KEY) "${credential.title} 密钥" else page.title, font + 2, ink, true).apply {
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
                Page.PLAYBACK -> playback()
                Page.MINUTES -> minutes()
                Page.VOICE -> voice()
                Page.THEME -> theme()
                Page.SYSTEM -> systemSettings()
                Page.LIBRARY -> library()
                Page.TAGS -> tags()
                Page.TRANSFER -> transfer()
                Page.KEY -> key()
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
        if (!flag("reduceMotion")) {
            panel.alpha = .7f
            panel.animate().alpha(1f).setDuration(125).start()
        }
    }

    private fun flag(key: String) = prefs.getBoolean(key, false)
    private fun set(key: String, on: Boolean) = prefs.edit().putBoolean(key, on).apply()
    private val baby get() = prefs.getBoolean("baby", true)
    private val mode get() = if (baby) "宝宝听" else "自己选"
    private val cap get() = prefs.getInt("cap", s.device.volumeCap).coerceIn(0, 100)

    private fun LinearLayout.overview() {
        if (!small) put(line(true).apply {
            background = shape(0xffdff2df.toInt())
            pad(16, 5)
            put(line().apply {
                put(label(mode, 18, bold = true))
                gap(4)
                put(label("空闲 ${s.idleMinutes} 分钟后休眠", 14, muted))
            }, 0, WRAP_CONTENT, 1f)
            put(icon(R.drawable.art_bud, null), dp(72), dp(72))
            click { show(Page.THEME) }
        })
        note("日常使用")
        card {
            item(R.drawable.u_headphones, "播放与休眠", "上限 $cap%") { show(Page.PLAYBACK) }
            item(R.drawable.u_book, "故事后提问", checked = flag("storyInteraction")) {
                val on = !flag("storyInteraction")
                set("storyInteraction", on)
                if (!on) s.continueStory()
                else toast("故事结束后等待 8 秒，无回应自动跳过")
                show(page)
            }
            item(R.drawable.u_mic, "语音与对话", if (flag("mic")) "唤醒开" else "唤醒关") { show(Page.VOICE) }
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

    private fun LinearLayout.playback() {
        note("听音保护")
        card {
            val title = label("音量上限　$cap%", bold = true).apply { pad(4, 12) }
            put(title)
            put(SeekBar(home).apply {
                max = 100
                progress = cap
                minimumHeight = dp(48)
                contentDescription = "音量上限"
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onStartTrackingTouch(bar: SeekBar) {}
                    override fun onStopTrackingTouch(bar: SeekBar) {}
                    override fun onProgressChanged(bar: SeekBar, value: Int, user: Boolean) {
                        if (user && authorized) {
                            title.text = "音量上限　$value%"
                            prefs.edit().putInt("cap", value).apply()
                            s.volume()
                        }
                    }
                })
            })
            note("限制芽芽播放时的最大音量。")
        }
        note("省电与休眠")
        card {
            put(label("空闲休眠　${s.idleMinutes} 分钟", bold = true).apply { pad(4, 12) })
            put(line(true).apply {
                listOf(5, 15, 30, 0).forEachIndexed { index, n ->
                    val selected = n == s.idleMinutes || (n == 0 && s.idleMinutes !in listOf(5, 15, 30))
                    if (index != 0) gap(4)
                    put(label(if (n == 0) "自定义" else "$n 分钟", if (small) 13 else 14,
                        if (selected) Color.WHITE else ink, true).apply {
                        gravity = Gravity.CENTER
                        minHeight = dp(48)
                        background = shape(if (selected) green else 0xffeef3ef.toInt(), 12)
                        click {
                            if (n == 0) show(Page.MINUTES) else {
                                s.setIdleMinutes(n)
                                show(page)
                            }
                        }
                    }, 0, WRAP_CONTENT, 1f)
                }
            })
            note("无操作或有效对话时，到时停播并关麦。自动换歌不延时。")
        }
        card {
            val seconds = Settings.System.getInt(home.contentResolver, Settings.System.SCREEN_OFF_TIMEOUT, 0) / 1000
            item(R.drawable.u_moon, "自动熄屏", if (seconds > 0) "$seconds 秒" else "系统设置") {
                external(Settings.ACTION_DISPLAY_SETTINGS)
            }
            item(R.drawable.u_mic, "熄屏后唤醒", checked = flag("mic") && !s.screenMicOnly, enabled = flag("mic")) {
                set("screenMicOnly", !s.screenMicOnly)
                show(page)
            }
        }
        note("建议在系统中设为 30 秒熄屏。熄屏仍可听歌。开启本地唤醒后，可选择熄屏时继续唤醒。")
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

    private fun LinearLayout.voice() {
        val enabled = flag("mic")
        note("麦克风")
        card {
            item(R.drawable.u_mic, "本地语音唤醒", checked = enabled) {
                if (!enabled && home.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                    if (!systemRequest(42) { home.requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 42) })
                        toast("无法请求麦克风权限")
                } else {
                    set("mic", !enabled)
                    s.microphone(!enabled)
                    show(page)
                }
            }
            item(R.drawable.u_headphones, "播放时仅按键唤醒", checked = flag("buttonDuringPlayback")) {
                set("buttonDuringPlayback", !flag("buttonDuringPlayback"))
                s.updateWakePolicy()
                show(page)
            }
        }
        note("唤醒和说话检测在本机完成。播放时仅按键唤醒可以减少误触。")
        note("服务密钥 · 仅保存在这台设备")
        card {
            for (kind in Credential.entries) {
                item(R.drawable.u_key, "${kind.title} 密钥",
                    if (ParentKey(home,kind).fingerprint == null) "未设置" else "已保存") {
                    credential = kind
                    show(Page.KEY)
                }
            }
        }
        note("在线对话 · 默认关闭")
        note("开启后，唤醒或点按说话时的有效语音会发送给 DeepSeek 识别和对话。回复文字交给所选服务朗读，可能产生费用。")
        card {
            val online = flag(VoiceProfile.ONLINE)
            val mini = flag(VoiceProfile.MINIMAX)
            item(R.drawable.u_mic, "允许在线对话", checked = online) {
                if (!online && ParentKey(home).fingerprint == null) toast("请先保存 DeepSeek 密钥")
                else if (!online && mini && ParentKey(home,Credential.MINIMAX).fingerprint == null)
                    toast("请先保存 MiniMax 密钥")
                else {
                    set(VoiceProfile.ONLINE, !online)
                    s.resetVoice()
                    show(page)
                }
            }
            item(R.drawable.u_headphones, "MiniMax 朗读", checked = mini) {
                if (!mini && ParentKey(home,Credential.MINIMAX).fingerprint == null)
                    toast("请先保存 MiniMax 密钥")
                else {
                    set(VoiceProfile.MINIMAX, !mini)
                    s.resetVoice()
                    show(page)
                }
            }
        }
        note(if (flag(VoiceProfile.MINIMAX)) "当前音色 · MiniMax 温暖少女" else "当前音色 · DeepSeek 海星")
        note("开启本地语音唤醒后，直接说“你好芽芽”。只喊名字时会听到“我在”。休眠后需先点屏幕。")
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
        note("两种首页共用同一份曲库、收藏和播放进度。")
        card {
            item(R.drawable.u_sun, "减少动效", checked = flag("reduceMotion")) {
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
        val key = ParentKey(home.applicationContext,credential)
        note(key.fingerprint?.let { "已保存 · 指纹 $it" } ?: "尚未设置")
        note("密钥只加密保存在本机。更新后请重新开启在线对话。")
        val input = field("输入新密钥", limit = 1025).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            if (Build.VERSION.SDK_INT >= 26) importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
        }
        password = input
        fun update(bytes: ByteArray?) {
            input.text.clear()
            set(VoiceProfile.ONLINE, false)
            s.resetVoice()
            keyWorker.execute {
                val message = try {
                    if (bytes == null) { key.clear(); "已清除本机密钥" }
                    else { key.replace(bytes); "已加密保存" }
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
        val keyWorker = Executors.newSingleThreadExecutor()
    }
}
