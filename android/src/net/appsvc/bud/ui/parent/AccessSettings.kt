package net.appsvc.bud.ui.parent

import android.app.TimePickerDialog
import android.widget.LinearLayout
import net.appsvc.bud.Home
import net.appsvc.bud.R
import net.appsvc.bud.Session
import net.appsvc.bud.parent.ParentKey
import net.appsvc.bud.access.AccessSchedule
import net.appsvc.bud.access.PlayWindow
import net.appsvc.bud.access.window

internal class AccessSettings(home: Home, private val s: Session, private val panel: ParentPanel) : ParentViews(home) {
    private val prefs = s.prefs
    private var picker: TimePickerDialog? = null

    fun close() { picker?.dismiss(); picker = null }

    private fun update() {
        AccessSchedule.reconcile(home)
        panel.refreshSettings()
    }

    private fun pick(start: Boolean) {
        val hours = prefs.window()
        val value = if (start) hours.start else hours.end
        picker = TimePickerDialog(home, { _, hour, minute ->
            if (!panel.isCurrent(ParentPanel.Page.ACCESS)) return@TimePickerDialog
            val result = hour * 60 + minute
            if (result == (if (start) hours.end else hours.start)) {
                toast("开始和结束时间不能相同。全天可用请关闭限时。")
            } else {
                prefs.edit().putInt(if (start) "access.start" else "access.end", result).apply()
                update()
            }
        }, value / 60, value % 60, true).apply { show() }
    }

    fun render(body: LinearLayout) = with(body) {
        val hours = prefs.window()
        note(if (s.restricted) "休息中 · ${hours.label} 可用" else "每天 · ${hours.label}")
        card {
            item(R.drawable.u_moon, "限制可用时间", checked = hours.enabled) {
                set("access.enabled", !hours.enabled)
                update()
            }
            if (hours.enabled) {
                item(R.drawable.u_sun, "开始", PlayWindow.format(hours.start)) { pick(true) }
                item(R.drawable.u_moon, "结束", PlayWindow.format(hours.end)) { pick(false) }
                val supported = AccessSchedule.canSwitch(home)
                val wifi = prefs.getBoolean(AccessSchedule.WIFI, true)
                item(R.drawable.u_wifi, "休息时关闭 Wi-Fi", checked = supported && wifi, enabled = supported) {
                    set(AccessSchedule.WIFI, !wifi)
                    update()
                }
                note(AccessSchedule.wifiNote(home, prefs))
            }
        }
        note("按设备本地时间执行。到点停播、关麦，保留家长入口和已设提醒。下次开放不会自动续播。")
        note("允许孩子使用的内容")
        card {
            listOf("儿歌", "音乐", "故事", "陪我学", "云故事").forEachIndexed { index, title ->
                val on = s.access.allows(index)
                item(if (index < 2) R.drawable.u_music else R.drawable.u_book, title, checked = on, readBack = { s.access.allows(index) }) {
                    val current = s.access.allows(index)
                    if (index == 4 && !current && ParentKey(home).fingerprint == null) {
                        toast("请先在 AI 语音与对话中保存 DeepSeek 密钥")
                        return@item
                    }
                    set("media.$index", !current)
                    s.mediaChanged()
                }
            }
            note("关闭后立即停止该类内容，并从曲库、收藏和语音点播中隐藏。文件和收藏记录会保留。")
            note("云故事由芽芽联网现编、朗读，会产生费用。点选和语音点播共用此开关。")
        }
    }
}
