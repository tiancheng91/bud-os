package net.appsvc.bud.ui.parent

import android.content.res.ColorStateList
import android.widget.LinearLayout
import android.widget.SeekBar
import net.appsvc.bud.Home
import net.appsvc.bud.Session

internal class ParentVolumes(home: Home, private val session: Session) : ParentViews(home) {
    private val heading = label("",bold=true)
    private val slider = SeekBar(home)
    private var dragging = false

    fun refresh() {
        if (dragging) return
        val value = session.mediaPercent
        slider.progress = value
        slider.isEnabled = session.volumeAdjustable
        heading.text = "系统媒体音量　$value%"
    }

    fun render(body: LinearLayout) = with(body) {
        card {
            put(heading.apply { pad(4, 12) })
            put(slider.apply {
                max = 100
                progressTintList = ColorStateList.valueOf(green)
                thumbTintList = ColorStateList.valueOf(green)
                minimumHeight = dp(48)
                contentDescription = "系统媒体音量"
                setOnSeekBarChangeListener(object: SeekBar.OnSeekBarChangeListener {
                    override fun onStartTrackingTouch(bar: SeekBar) { dragging=true }
                    override fun onStopTrackingTouch(bar: SeekBar) {
                        dragging=false
                        session.setMediaPercent(bar.progress)
                        refresh()
                    }
                    override fun onProgressChanged(bar: SeekBar, value:Int, user:Boolean) {
                        if(!user) return
                        if(dragging) heading.text="系统媒体音量　$value%"
                        else {
                            session.setMediaPercent(value)
                            refresh()
                        }
                    }
                })
            })
            refresh()
            note(if (session.volumeAdjustable) "音乐、故事和芽芽说话共用系统音量。调整后也会影响其他应用。"
                else "这台设备的媒体音量由系统固定。")
        }
    }
}
