@file:Suppress("DEPRECATION")
package net.appsvc.bud.ui.parent

import net.appsvc.bud.Home
import net.appsvc.bud.access.window
import net.appsvc.bud.R
import net.appsvc.bud.Session
import net.appsvc.bud.voice.KwsTrial

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager.LayoutParams.FLAG_SECURE
import android.view.inputmethod.InputMethodManager
import android.widget.*

/** Only a matching, short-lived system result may resume an authorized settings page. */
internal class ParentPanel(home: Home, private val s: Session, private val exit: () -> Unit) : ParentViews(home) {
    enum class Page(val title: String) {
        UPDATE("关于芽芽"),
        ACCESS("可用时间与内容"), REPLIES("常用应答"), SKILLS("陪伴与技能"), BIRTHDAY("宝宝生日"), REMINDERS("定时提醒"),
        LEARNING("启蒙与成长"), LESSONS("启蒙技能"), TOPICS("学习主题"),
        GROWTH("成长记录"), LESSON_CACHE("学习语音缓存"),
        USAGE("AI 用量与费用"), MAIN("家长中心"), HELP("使用帮助"), POWER("唤醒与休眠"), VOLUME("播放音量"), VOICE("AI 语音与对话"), LIBRARY("曲库管理"),
        D10_APPS("应用列表"), ACTIVITY("使用时长"), DEVELOPER("开发者选项"), SCREEN("暗屏与锁屏"), TIMER("睡眠定时器"),
        THEME("首页与动效"), SYSTEM("安全与系统"), MINUTES("自定义休眠"),
        TAGS("修正曲目标签"), TRANSFER("Wi-Fi 传歌"), KEY("DeepSeek 密钥"), HISTORY("对话记录")
    }
    private val root = FrameLayout(home)
    private val handler = Handler(Looper.getMainLooper())
    private val timeout = Runnable { leave() }
    private val prefs = s.prefs
    private var page = Page.MAIN
    private var birthdayOrigin = Page.SKILLS
    private var powerOrigin = Page.MAIN
    private var updates:AppUpdate?=null
    private var pin: ParentPin? = null
    private var authorized = false
    private var closed = false
    private val access = AccessSettings(home, s, this)
    private val power = PowerSettings(home, s, this)
    private val learning by lazy { LearningSettings(home, s, this) }
    private val voice = VoiceSettings(home, s, this)
    private val library = LibrarySettings(home, s, this)
    private var requestCode = -1
    private var deadline = 0L
    val waitingForSystem get() = authorized && !closed && requestCode >= 0 &&
        android.os.SystemClock.elapsedRealtime() < deadline

    fun systemRequest(code: Int, launch: () -> Unit): Boolean {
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
        else if (code == PowerSettings.REQUEST_LOCK) power.lockRequestReturned()
        return valid
    }

    fun isCurrent(dest: Page) = authorized && !closed && dest == page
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
        handler.postDelayed(timeout, if (page == Page.TRANSFER || voice.configuring || page == Page.UPDATE) 300_000 else 60_000)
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
    private val usage = UsagePage(home, this)
    private val activityPage = ActivityPage(home, s)
    var usageDate: Long? = null
    private var historyOrigin = Page.VOICE
    private var volumes: ParentVolumes? = null
    fun refreshVolume() = volumes?.refresh()
    fun onRestricted() {
        if (voice.configuring || isCurrent(Page.REPLIES) || isCurrent(Page.TRANSFER)) show(Page.MAIN)
    }

    private fun reset() {
        updates?.close();updates=null
        usage.close()
        activityPage.close()
        access.close()
        replies?.close()
        replies = null
        volumes = null
        root.windowToken?.let { home.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(it, 0) }
        pin?.close()
        pin = null
        library.stopTransfer()
        voice.clearInput()
        if (!secureBefore) home.window.clearFlags(FLAG_SECURE)
        scroll?.let { positions[page] = it.scrollY }
        scroll = null
        root.removeAllViews()
    }

    fun back() {
        if (!authorized) return leave()
        if (voice.configuring) return show(Page.KEY)
        if (pin != null) return show(Page.SYSTEM)
        when (page) {
            Page.BIRTHDAY -> show(birthdayOrigin)
            Page.LESSONS, Page.TOPICS, Page.GROWTH, Page.LESSON_CACHE -> show(Page.LEARNING)
            Page.REMINDERS -> show(Page.SKILLS)
            Page.MAIN -> leave()
            Page.POWER -> show(powerOrigin)
            Page.MINUTES, Page.SCREEN, Page.TIMER -> show(Page.POWER)
            Page.HISTORY -> show(historyOrigin)
            Page.REPLIES, Page.KEY -> show(Page.VOICE)
            Page.TAGS, Page.TRANSFER -> show(Page.LIBRARY)
            else -> show(Page.MAIN)
        }
    }

    private fun showPin(change: Boolean) {
        if (closed || change && !authorized) return
        reset()
        val firstSetup = !change && !prefs.contains("pin")
        val keypad = ParentPin(home, prefs, change, ::back) {
            authorized = true
            if (firstSetup) showSetupComplete() else show(if (change) Page.SYSTEM else Page.MAIN)
        }
        pin = keypad
        root.addView(keypad.view())
    }

    private val sharingLabel = "分享使用统计"

    private fun showSetupComplete() {
        reset()
        touch()
        val share = CheckBox(home).apply {
            text = "允许分享设备和使用信息，改善体验"
            setTextColor(ink)
            textSize = 15f
            minHeight = dp(48)
            isChecked = true
        }
        val finish = label("同意分享并完成", font, android.graphics.Color.WHITE, true).apply {
            gravity = Gravity.CENTER
            minHeight = dp(48)
            background = shape(green, 24)
            click {
                if (!closed && authorized && isAttachedToWindow) {
                    if (share.isChecked) s.metrics.consent(true)
                    show(Page.MAIN)
                }
            }
        }
        share.setOnCheckedChangeListener { _, checked ->
            finish.text = if (checked) "同意分享并完成" else "完成"
        }
        val content = line().apply {
            gravity = Gravity.CENTER
            pad(22, 12)
            put(icon(R.drawable.art_bud, null), dp(64), dp(64))
            gap(10)
            put(label("家长密码已设置", font + 5, bold = true).apply { gravity = Gravity.CENTER })
            gap(16)
            put(share)
            gap(12)
            put(finish)
        }
        root.addView(ScrollView(home).apply {
            setBackgroundColor(0xfff6f8f2.toInt())
            isFillViewport = true
            addView(content, MATCH_PARENT, WRAP_CONTENT)
        })
    }

    fun show(dest: Page) {
        if (!authorized || closed) return
        val refreshing = dest == page && scroll != null
        if (dest == Page.HISTORY && page != Page.HISTORY) historyOrigin = page
        if (dest == Page.USAGE && page != Page.HISTORY) usageDate = null
        if (dest == Page.BIRTHDAY && page != Page.BIRTHDAY) birthdayOrigin = page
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
                Page.D10_APPS -> if (s.device.id=="d10") d10Apps()
                Page.DEVELOPER -> developer()
                Page.ACCESS -> access.render(this)
                Page.REPLIES -> ReplySettings(home, s).also { replies = it }.render(this) { show(Page.REPLIES) }
                Page.SKILLS -> CompanionSettings(home,s) { show(page) }.show(this,
                    { show(Page.BIRTHDAY) }, { show(Page.REMINDERS) })
                Page.BIRTHDAY -> CompanionSettings(home,s) { show(page) }.birthday(this,::back)
                Page.REMINDERS -> CompanionSettings(home,s) { show(page) }.reminders(this) {
                    if (Build.VERSION.SDK_INT >= 31 && !systemRequest(46) {
                        home.startActivityForResult(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                            Uri.parse("package:${home.packageName}")),46)
                    }) toast("请在系统设置中允许闹钟和提醒")
                }
                Page.LEARNING -> learning.render(this)
                Page.LESSONS -> learning.skills(this)
                Page.TOPICS -> learning.topics(this)
                Page.GROWTH -> GrowthPage(home, this@ParentPanel).render(this)
                Page.LESSON_CACHE -> learning.cache(this)
                Page.USAGE -> usage.render(this)
                Page.ACTIVITY -> activityPage.render(this)
                Page.UPDATE -> about()
                Page.HELP -> ParentHelp(home, s).render(this)
                Page.POWER -> power.render(this)
                Page.SCREEN -> power.display(this)
                Page.TIMER -> power.timer(this)
                Page.VOLUME -> ParentVolumes(home, s).also { volumes = it }.render(this)
                Page.MINUTES -> power.minutes(this)
                Page.VOICE -> voice.render(this)
                Page.THEME -> theme()
                Page.SYSTEM -> systemSettings()
                Page.LIBRARY -> library.render(this)
                Page.TAGS -> library.tags(this)
                Page.TRANSFER -> library.transfer(this)
                Page.KEY -> voice.key(this)
                Page.HISTORY -> voice.history(this, if (historyOrigin == Page.USAGE) usageDate else null)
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
        if (y > 0) scroller.addOnLayoutChangeListener(object : View.OnLayoutChangeListener {
            override fun onLayoutChange(v: View, l: Int, t: Int, r: Int, b: Int,
                oldL: Int, oldT: Int, oldR: Int, oldB: Int) {
                v.removeOnLayoutChangeListener(this)
                scroller.scrollTo(0, y)
            }
        })
        if (!refreshing && !reducedMotion) {
            panel.alpha = .7f
            panel.animate().alpha(1f).setDuration(125).start()
        }
    }

    private val baby get() = prefs.getBoolean("baby", true)
    private val mode get() = if (baby) "宝宝听" else "自己选"

    private val version by lazy { "v" + home.packageManager.getPackageInfo(home.packageName, 0).versionName.orEmpty() }

    private fun LinearLayout.about() {
        gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
        val repo = "https://github.com/tiancheng91/bud-os"
        val edition = if (s.device.id == "d10") "D10" else "手机通用版"
        gap(8)
        put(icon(R.drawable.art_bud, null), dp(72), dp(72))
        gap(6)
        put(label("芽芽 BudOS", font + 5, bold = true).apply { gravity = Gravity.CENTER })
        gap(4)
        put(label("$version  ·  $edition", font - 2, muted).apply { gravity = Gravity.CENTER })
        put(label(repo.removePrefix("https://") + " ↗", font - 2, green).apply {
            gravity = Gravity.CENTER
            minHeight = dp(48)
            contentDescription = "官方仓库，$repo，点击打开，长按复制"
            click { openProjectLink(repo) }
            setOnLongClickListener { copyProjectLink(repo); true }
        })
        // Keep the header and links mounted while the download status changes.
        val updateArea = line()
        put(updateArea)
        AppUpdate(home, this@ParentPanel, s.device.id).also { updates = it }.render(updateArea)
        note("帮助与反馈")
        card {
            item(R.drawable.u_speaking, "问题反馈", "GitHub") { openProjectLink("$repo/issues") }
            val license = label("", font - 2, muted).apply { visibility = View.GONE; pad(8, 10) }
            item(R.drawable.u_book, "开源许可", "MIT") {
                if (license.text.isEmpty()) {
                    license.text = home.assets.open("LICENSE-BudOS").bufferedReader().use { it.readText() }
                }
                license.visibility = if (license.visibility == View.GONE) View.VISIBLE else View.GONE
            }
            put(license)
        }
        put(label("© 2026 tiancheng91", font - 3, muted).apply { gravity = Gravity.CENTER; pad(0, 12) })
    }

    private fun copyProjectLink(url: String, prefix: String = "") {
        val copied = runCatching {
            home.getSystemService(ClipboardManager::class.java)
                .setPrimaryClip(ClipData.newPlainText("BudOS", url))
        }.isSuccess
        toast(if (copied) prefix + "已复制网址" else "请在手机浏览器打开 $url")
    }

    private fun openProjectLink(url: String) {
        if (!authorized || closed) return
        try {
            home.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: android.content.ActivityNotFoundException) {
            copyProjectLink(url, "未找到浏览器，")
        } catch (_: SecurityException) {
            copyProjectLink(url, "无法打开浏览器，")
        }
    }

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
        card {
            item(R.drawable.u_book, "使用帮助", "看懂当前设置") { show(Page.HELP) }
            item(R.drawable.u_settings, "关于芽芽", version) { show(Page.UPDATE) }
        }
        note("日常使用")
        card {
            item(R.drawable.u_sun, "可用时间与内容", prefs.window().label) { show(Page.ACCESS) }
            animationSwitch()
            item(R.drawable.u_moon, "唤醒与休眠", sleepSummary) { show(Page.POWER) }
            item(R.drawable.u_headphones, "播放音量", "系统媒体") { show(Page.VOLUME) }
            item(R.drawable.u_book, "故事后提问", checked = flag("storyInteraction"), readBack = { flag("storyInteraction") }) {
                val on = !flag("storyInteraction")
                set("storyInteraction", on)
                if (!on) s.continueStory()
                else toast("故事结束后等待 10 秒，无回应自动跳过")
            }
            item(R.drawable.u_sparkles, "启蒙与成长", "陪我学、成长记录") { show(Page.LEARNING) }
            item(R.drawable.u_sun, "陪伴与技能", "生日、提醒") { show(Page.SKILLS) }
            item(R.drawable.u_mic, "AI 语音与对话", s.voiceMode) { show(Page.VOICE) }
            item(R.drawable.u_book, "使用时长", "时段与播放次数") { show(Page.ACTIVITY) }
            item(R.drawable.u_book, "AI 用量与费用", "按日查看") { show(Page.USAGE) }
        }
        if (s.device.id=="d10") d10Tools()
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
            item(R.drawable.u_settings, if (s.device.id=="d10") "芽芽开发者选项" else "开发者选项", "芽芽 119") { show(Page.DEVELOPER) }
        }
        action("锁定并返回首页", onClick = ::leave)
    }

    private fun openD10(vararg targets:Intent):Boolean {
        if (s.device.id!="d10" || !authorized || closed || waitingForSystem) return false
        for (intent in targets) {
            if (systemRequest(43) { home.startActivityForResult(intent,43) }) return true
        }
        return false
    }

    private fun systemPage(component:String) =
        Intent().setClassName("com.android.settings","com.android.settings."+component)

    private fun openStorage() {
        if (!openD10(Intent(Settings.ACTION_INTERNAL_STORAGE_SETTINGS),
                Intent(Settings.ACTION_MEMORY_CARD_SETTINGS))) {
            toast("请打开系统设置 → 存储 → 文件")
        } else toast("请在存储页面点「文件」")
    }

    private fun files(folder:String="") {
        val uri=Uri.Builder().scheme("content").authority("com.android.externalstorage.documents")
            .appendPath("document").appendPath("primary:"+folder).build()
        val view=Intent(Intent.ACTION_VIEW).setDataAndType(uri,"vnd.android.document/directory")
        if (!openD10(view.setPackage("com.android.documentsui"),
                Intent(Intent.ACTION_MAIN).setClassName("com.android.documentsui","com.android.documentsui.files.FilesActivity"),
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage("com.android.documentsui"),
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage("com.google.android.documentsui"))) {
            openStorage()
        }
    }

    private fun LinearLayout.d10Tools() {
        note("D10 系统工具")
        card {
            item(R.drawable.u_settings,"系统设置","原生设置") {
                if (!openD10(Intent(Settings.ACTION_SETTINGS),systemPage("Settings"))) toast("系统设置不可用")
            }
            item(R.drawable.u_settings,"系统开发者选项","USB 调试") {
                if (!openD10(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS),
                        systemPage("Settings\$DevelopmentSettingsDashboardActivity"),
                        systemPage("Settings\$DevelopmentSettingsActivity"),
                        systemPage("DevelopmentSettings"))) {
                    toast("请先在关于设备中连续点版本号 7 次")
                    openD10(Intent(Settings.ACTION_DEVICE_INFO_SETTINGS),Intent(Settings.ACTION_SETTINGS))
                }
            }
            item(R.drawable.u_home,"应用列表","打开其他应用") { show(Page.D10_APPS) }
            item(R.drawable.u_folder,"文件管理器","内部存储") { files() }
            item(R.drawable.u_folder,"蓝牙接收目录","bluetooth") { files("bluetooth") }
            item(R.drawable.u_folder,"存储 → 文件","备用入口") { openStorage() }
        }
    }

    private data class AppRow(val pkg:String, val title:String, val enabled:Boolean)

    private fun LinearLayout.d10Apps() {
        note("点应用名称打开。已停用的应用可进入系统详情页尝试启用。")
        val list=line()
        put(list)
        list.note("正在读取应用…")
        val pm=home.packageManager
        kotlin.concurrent.thread(name="bud-app-list") {
            val result=runCatching {
                val launchable=pm.queryIntentActivities(Intent(Intent.ACTION_MAIN)
                    .addCategory(Intent.CATEGORY_LAUNCHER),0)
                    .filter { it.activityInfo.exported }.map { it.activityInfo.packageName }.toSet()
                pm.getInstalledApplications(PackageManager.MATCH_DISABLED_COMPONENTS)
                    .filter { it.packageName!=home.packageName && (it.packageName in launchable || !it.enabled) }
                    .map { app ->
                        val name=runCatching { app.loadLabel(pm).toString() }.getOrDefault(app.packageName)
                        AppRow(app.packageName,name.lineSequence().first().take(42),app.enabled)
                    }.sortedWith(compareBy<AppRow> { !it.enabled }.thenBy { it.title })
            }
            handler.post {
                if (!isCurrent(Page.D10_APPS) || !list.isAttachedToWindow) return@post
                list.removeAllViews()
                val rows=result.getOrNull()
                if (rows.isNullOrEmpty()) {
                    list.note(if(rows==null)"无法读取应用列表，请打开系统设置" else "没有其他可显示的应用")
                    return@post
                }
                list.card {
                    for (row in rows) {
                        item(R.drawable.u_home,row.title,if(row.enabled) row.pkg else "已停用 · 去启用") {
                            if (!isCurrent(Page.D10_APPS)) return@item
                            if (!row.enabled) {
                                if (!openD10(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                        Uri.fromParts("package",row.pkg,null)))) toast("请到系统设置中启用")
                            } else {
                                runCatching {
                                    val launch=checkNotNull(pm.getLaunchIntentForPackage(row.pkg))
                                    home.startActivity(launch)
                                }.onFailure { toast("应用无法打开，请检查系统设置") }
                            }
                        }
                    }
                }
            }
        }
    }

    fun LinearLayout.animationSwitch() {
        val enabled = prefs.getBoolean("quietScreen", true)
        item(R.drawable.u_moon, "息屏动画", checked = enabled, readBack = { prefs.getBoolean("quietScreen", true) }) {
            set("quietScreen", !prefs.getBoolean("quietScreen", true))
        }
    }

    private fun LinearLayout.developer() {
        note("本地唤醒 · 芽芽 119（FunASR）")
        note("说「你好芽芽」唤醒，识别在设备上完成。")
        if (!flag("mic")) note("请在「AI 语音与对话」选择语音唤醒。")
        if (s.device.id != "d10") return
        val enabled = flag(KwsTrial.KEY)
        card {
            item(R.drawable.u_mic, "KWS 静音门控", checked = enabled, readBack = { flag(KwsTrial.KEY) }) {
                set(KwsTrial.KEY, !flag(KwsTrial.KEY))
            }
            note("仅在待机时生效。安静 1.5 秒后暂停唤醒词推理，听到声音时补入最多 0.6 秒音频。麦克风仍开着，轻声或远处呼唤可能漏听。")
        }
        note("待机对比 · 本次服务运行期间")
        card {
            for (trial in s.kwsTrials) {
                val total = trial.frames
                val percent = if (total == 0L) "—" else "${trial.skipped*100/total}%"
                val mode = if (trial.enabled) "开启" else "关闭"
                put(label("门控$mode", bold = true))
                note("待机 ${total/50} 秒　跳过 $percent　命中 ${trial.hits} 次")
            }
            action("清零两组统计") { s.clearKwsTrials(); refreshSettings() }
        }
        note("退出家长中心后，在相同环境下分别测试。播放和对话不计入。跳过比例已扣除补入的音频，不代表省电比例。")
    }

    fun external(vararg actions: String) {
        for (action in actions) {
            if (systemRequest(43) { home.startActivityForResult(Intent(action), 43) }) return
        }
        toast("此设备未提供对应的系统设置")
    }

    private val sleepSummary get() = when {
        s.sleepRemainingMinutes > 0 -> "定时剩余 ${s.sleepRemainingMinutes} 分钟"
        flag("stayCharging") -> "电池供电 · ${s.sleepLabel}"
        else -> s.sleepLabel
    }

    fun voiceMode(body: LinearLayout) = with(body) {
        val deviceKeys = s.device.id == "d10"
        val modes = if (deviceKeys) listOf("按键唤醒", "关闭语音", "语音唤醒")
                    else listOf("关闭语音", "语音唤醒")
        put(label("语音模式", bold = true).apply { pad(4, 12) })
        choices(modes, modes.indexOf(s.voiceMode)) { index ->
            val mode = modes[index]
            if (mode == s.voiceMode) return@choices
            val enabled = mode != "关闭语音"
            if (enabled && home.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                if (systemRequest(42) { home.requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 42) }) {
                    if (deviceKeys) set("keywordWake", mode == "语音唤醒")
                } else toast("无法请求麦克风权限")
            } else {
                prefs.edit().putBoolean("mic", enabled).apply {
                    if (deviceKeys) putBoolean("keywordWake", mode == "语音唤醒")
                }.apply()
                s.applyPowerPolicy()
                refreshSettings()
            }
        }
        when (s.voiceMode) {
            "按键唤醒" -> note("长按橙色键或轻点 A 说话，对话结束自动关麦。")
            "语音唤醒" -> note("在本机监听“你好芽芽”。语音点歌和问答还需联网。")
            else -> note("麦克风已关闭，仍可手动播放。")
        }
    }

    private fun LinearLayout.theme() {
        note("息屏动画样式")
        card {
            val styles = line()
            fun renderStyles() {
                styles.removeAllViews()
                styles.choices(listOf("A 微光球", "B 芽芽声点"), if (flag("quietOrb")) 0 else 1) {
                    set("quietOrb", it == 0)
                    renderStyles()
                }
            }
            gap(8)
            put(styles)
            renderStyles()
            note("在家长中心开启息屏动画后生效。节能或减少动效时显示静态图案。")
        }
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
                checked = eco || flag("reduceMotion"), enabled = !eco, readBack = { flag("reduceMotion") }) {
                set("reduceMotion", !flag("reduceMotion"))
            }
        }
    }

    private fun LinearLayout.systemSettings() {
        note("家长权限")
        card {
            item(R.drawable.u_lock, "更改家长密码") { showPin(true) }
            item(R.drawable.u_home, "系统默认桌面") { external(Settings.ACTION_HOME_SETTINGS) }
        }
        note("使用统计（可选）")
        card {
            item(R.drawable.u_book, sharingLabel,
                checked = s.metrics.enabled, readBack = { s.metrics.enabled }) {
                s.metrics.consent(!s.metrics.enabled)
            }
        }
        note("分享设备型号、版本及功能使用情况等基础统计，不含音乐和聊天内容。")
        note("当前设备配置 · ${s.device.id}。家长密码仅保护芽芽内的管理功能。离开应用后自动上锁。")
        action("结束会话并休眠", true) {
            leave()
            s.sleep()
        }
    }
}
