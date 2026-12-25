package net.appsvc.bud.ui.parent

import android.content.res.ColorStateList
import android.media.AudioManager
import android.widget.LinearLayout
import android.widget.SeekBar
import net.appsvc.bud.Home
import net.appsvc.bud.R
import net.appsvc.bud.Session

/** Use the same limits and actual stream readback as hardware keys and voice commands. */
internal class ParentVolumes(home: Home, private val session: Session, private val refresh: () -> Unit) :
    ParentViews(home) {
    private val prefs = session.prefs
    private val cap get() = prefs.getInt("cap", session.device.volumeCap).coerceIn(0, 100)
    private val readers = mutableListOf<() -> Unit>()

    fun render(body: LinearLayout) = with(body) {
        val audio = home.getSystemService(AudioManager::class.java)
        val canAdjust = !audio.isVolumeFixed && audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC) > 0
        val system = canAdjust && prefs.getBoolean("systemVolume", false)
        note("听音保护")
        card {
            slider("音量上限", { cap }) {
                prefs.edit().putInt("cap", it).apply()
                session.volume()
            }
            note(if (system) "限制芽芽可设置的系统媒体档位。其他应用仍可调节系统音量。"
                else "音乐和朗读均受此上限约束。百分比表示音量设置，不代表实际响度。")
        }
        note("松手后生效")
        card {
            slider(if (system) "系统媒体音量" else "音乐音量", { session.volumePercent("media") }) {
                session.setVolumePercent("media", it)
            }
            slider("AI 朗读音量", { session.volumePercent("voice") }) {
                session.setVolumePercent("voice", it)
            }
            note(if (system) "系统音量按设备档位调整。朗读可单独调低，系统静音时也会静音。"
                else "只调整芽芽内的音量。系统媒体音量为零时，音乐和朗读都听不到。")
        }
        note("调节方式")
        card {
            note(if (canAdjust) "开启后，芽芽的音乐滑杆、音量按键和调音指令会改变整台设备的媒体音量，也会影响其他应用。"
                else "当前设备使用固定媒体音量，只能在芽芽内调节。")
            item(R.drawable.u_headphones, "直接调节系统音量", checked = system, enabled = canAdjust) {
                prefs.edit().putBoolean("systemVolume", !system).apply()
                session.volume()
                refresh()
            }
        }
    }

    private fun LinearLayout.slider(title: String, read: () -> Int, save: (Int) -> Unit) {
        val heading = label(title, bold = true).apply { pad(4, 10) }
        put(heading)
        val bar = SeekBar(home).apply {
            max = 100
            progressTintList = ColorStateList.valueOf(green)
            thumbTintList = ColorStateList.valueOf(green)
            minimumHeight = dp(48)
            contentDescription = title
        }
        put(bar)
        fun display(value: Int) { heading.text = "$title　$value%" }
        fun sync() {
            val actual = read().coerceIn(0, 100)
            bar.progress = actual
            display(actual)
        }
        readers.add(::sync)
        sync()
        bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            private var dragging = false
            private fun commit(value: Int) {
                if (!bar.isAttachedToWindow) return
                save(value)
                readers.forEach { it() }
            }
            override fun onStartTrackingTouch(bar: SeekBar) { dragging = true }
            override fun onStopTrackingTouch(bar: SeekBar) {
                dragging = false
                commit(bar.progress)
            }
            override fun onProgressChanged(bar: SeekBar, value: Int, user: Boolean) {
                if (!user) return
                display(value)
                // A key or accessibility action doesn't send a touch-stop callback.
                if (!dragging) commit(value)
            }
        })
    }
}
