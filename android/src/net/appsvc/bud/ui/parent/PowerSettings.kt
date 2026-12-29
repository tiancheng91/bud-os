package net.appsvc.bud.ui.parent

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Intent
import android.provider.Settings
import android.text.InputType
import android.widget.LinearLayout
import net.appsvc.bud.Home
import net.appsvc.bud.R
import net.appsvc.bud.Session
import net.appsvc.bud.power.BudAdmin
import net.appsvc.bud.ui.parent.ParentPanel.Page

internal class PowerSettings(
    home: Home,
    private val s: Session,
    private val panel: ParentPanel
) : ParentViews(home) {
    private val prefs = s.prefs

    private enum class Preset(val key: String, val title: String, val dim: Int, val follow: Int, val idle: Int) {
        ECO("eco", "节能", 15, 5, 10),
        NORMAL("normal", "日常陪伴", 60, 8, 15),
        ALWAYS("always", "常驻陪伴", 60, 10, 15)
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
        if (preset == Preset.ECO) s.setIdleMinutes(preset.idle) else s.restoreAutoSleep()
        policyChanged()
    }

    private fun policyChanged() {
        s.applyPowerPolicy()
        panel.refreshSettings()
    }

    private fun togglePolicy(key: String, value: Boolean = !flag(key)) {
        set(key, value)
        policyChanged()
    }

    fun render(body: LinearLayout) = with(body) {
        val preset = Preset.entries.firstOrNull { it.key == prefs.getString("powerMode", "normal") }
            ?: Preset.NORMAL
        val follow = prefs.getInt("followSeconds", 8)
        val dim = prefs.getInt("dimSeconds", 60)
        val mic = flag("mic")
        note("先选模式，再微调。切换模式会重设下方的唤醒和时间选项。")
        card {
            gap(8)
            choices(Preset.entries.map { it.title }, preset.ordinal) { usePreset(Preset.entries[it]) }
            note(when (preset) {
                Preset.ECO -> "默认减少动效，暗屏关麦，播放时用按键说话。"
                Preset.NORMAL -> "默认 60 秒暗屏，待机 5 分钟、播放 15 分钟无操作后休眠。"
                Preset.ALWAYS -> "默认充电时保持待机，拔电后恢复空闲休眠。"
            })
        }
        card {
            with(panel) { this@card.animationSwitch() }
            note("只在空闲到时后显示听音动画。主页和播放页可直接语音交互。双击屏幕或连按两次语音键恢复原页面。亮屏时单按对话键进入聊天页。")
            note("暗屏后仍可唤醒时，聆听和回答会显示动画。系统熄屏后能否亮屏取决于设备。")
        }
        note("播放与休眠")
        card {
            item(R.drawable.u_moon, "睡眠定时器",
                if (s.sleepRemainingMinutes > 0) "剩余 ${s.sleepRemainingMinutes} 分钟" else "固定时间停播") {
                panel.show(Page.TIMER)
            }
            item(R.drawable.u_sun, "暗屏与锁屏", "${dim} 秒") { panel.show(Page.SCREEN) }
            item(R.drawable.u_home, "充电时保持待机", checked = flag("stayCharging")) {
                togglePolicy("stayCharging")
            }
        }
        card {
            put(label(s.sleepLabel, bold = true).apply { pad(4, 12) })
            val minutes = listOf(-1, 5, 15, 0)
            choices(listOf("自动", "5 分钟", "15 分钟", "自定义"),
                if (s.autoSleep) 0 else minutes.indexOf(s.idleMinutes).let { if (it < 0) 3 else it }) { i ->
                if (minutes[i] == 0) panel.show(Page.MINUTES) else {
                    if (minutes[i] == -1) s.restoreAutoSleep() else s.setIdleMinutes(minutes[i])
                    panel.refreshSettings()
                }
            }
            note("自动模式下，待机 5 分钟，放歌、讲故事或上课 15 分钟。固定时长适用于全部场景。自动换歌不续时，到时停播并关麦。")
        }
        note("唤醒与对话")
        card {
            panel.microphoneSwitch(this)
            item(R.drawable.u_mic, "暗屏后仍可唤醒", checked = mic && !s.screenMicOnly, enabled = mic) {
                togglePolicy("screenMicOnly", !s.screenMicOnly)
            }
            item(R.drawable.u_headphones, "播放时仅按键唤醒", checked = flag("buttonDuringPlayback"), enabled = mic) {
                togglePolicy("buttonDuringPlayback")
            }
            if (mic && flag("buttonDuringPlayback")) note("放歌、说话和讲故事时不响应唤醒词。想喊芽芽打断，请关闭此项。")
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

    fun timer(body: LinearLayout) = with(body) {
        val left = s.sleepRemainingMinutes
        note(if (left > 0) "距离休眠还剩约 $left 分钟" else "尚未定时")
        card {
            put(label(if (left > 0) "重新开始计时" else "多久后停止播放？", bold = true).apply { pad(4, 12) })
            val minutes = listOf(15, 30, 45, 60)
            choices(minutes.map { "$it 分钟" }, -1) {
                s.setSleepTimer(minutes[it])
                toast("${minutes[it]} 分钟后停播并休眠")
                panel.refreshSettings()
            }
            note("点选后立即计时，优先于空闲休眠和充电待机。期间操作不会延长时间。")
            item(R.drawable.u_mic, "定时期间关麦", checked = flag("timerMuteMic")) {
                togglePolicy("timerMuteMic")
            }
        }
        if (left > 0) action("取消定时器") {
            s.setSleepTimer(0)
            panel.refreshSettings()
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
        if (!panel.systemRequest(REQUEST_LOCK) { home.startActivityForResult(enable, REQUEST_LOCK) })
            toast("此设备未提供锁屏授权，请使用系统熄屏设置")
    }

    fun display(body: LinearLayout) = with(body) {
        val active = adminActive()
        val enabled = active && flag("lockScreen")
        val timeout = Settings.System.getInt(home.contentResolver, Settings.System.SCREEN_OFF_TIMEOUT, 0) / 1000
        note("芽芽空闲多久后暗屏")
        card {
            val seconds = listOf(15, 30, 60, 120)
            gap(8)
            choices(seconds.map { "$it 秒" }, seconds.indexOf(prefs.getInt("dimSeconds", 60))) {
                prefs.edit().putInt("dimSeconds", seconds[it]).apply()
                policyChanged()
            }
            note("听音动画空闲 10 秒后全黑并降至最低亮度。语音交互结束后重新计时。实际熄屏按系统设置，可能更早。")
            item(R.drawable.u_sun, "系统熄屏时间", if (timeout > 0) "$timeout 秒" else "去设置") {
                panel.external(Settings.ACTION_DISPLAY_SETTINGS)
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
                    panel.external(Settings.ACTION_SECURITY_SETTINGS, Settings.ACTION_SETTINGS)
                }
                note("关闭开关只停用自动锁屏。如需撤销权限，请在系统的「设备管理应用」中取消芽芽。")
            }
        }
    }

    fun minutes(body: LinearLayout) = with(body) {
        val input = field("空闲休眠（1 至 120 分钟）", s.idleMinutes.toString(), 3)
        input.inputType = InputType.TYPE_CLASS_NUMBER
        input.selectAll()
        action("保存", true) {
            val minutes = input.text.toString().toIntOrNull()
            if (minutes == null || minutes !in 1..120) toast("请输入 1 至 120 分钟")
            else { s.setIdleMinutes(minutes); panel.back() }
        }
        action("恢复自动休眠") { s.restoreAutoSleep(); panel.back() }
    }

    fun lockRequestReturned() {
        val enabled = adminActive()
        set("lockScreen", enabled)
        if (!enabled) toast("未启用锁屏，仍按系统设置熄屏")
    }

    companion object {
        const val REQUEST_LOCK = 44
    }
}
