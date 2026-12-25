package net.appsvc.bud.ui.parent

import android.graphics.Typeface
import android.util.TypedValue
import android.widget.TextView
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import net.appsvc.bud.Home
import net.appsvc.bud.R
import net.appsvc.bud.parent.ParentTransfer

/** Only an active, parent-authorized session displays the address and code. */
internal class TransferCard(home: Home, private val body: LinearLayout, back: () -> Unit,
                            retry: () -> Unit) : ParentViews(home) {
    private val state = label("正在连接…", font + 1, bold = true)
    private val timer = label("", font - 1, green, true)
    // A scrolling single-line TextView can center the URL outside the visible area.
    // Fit before measuring, including on the first frame and after rotation.
    private val address = object : TextView(home) {
        private val preferred = (if (small) 17 else 22) * viewport.unit *
            resources.configuration.fontScale.coerceIn(.9f, 1.24f)

        init {
            gravity = Gravity.CENTER
            pad(0, 6)
            setTextColor(ink)
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            textDirection = View.TEXT_DIRECTION_LTR
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val available = MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight - 2
            if (available > 0 && text.isNotEmpty()) {
                val probe = android.text.TextPaint(paint).apply { textSize = preferred }
                val natural = probe.measureText(text.toString())
                setTextSize(TypedValue.COMPLEX_UNIT_PX, preferred * minOf(1f, available / natural))
            }
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        }
    }
    private val received = label("", font - 2, muted)
    private val digits = line(true)
    private val details = line()
    private val reconnect = line()
    private var shown = false

    init {
        with(body) {
            put(line(true).apply {
                background = shape(0xffdff2e5.toInt())
                pad(12, 8)
                put(icon(R.drawable.u_wifi), dp(26), dp(26))
                gap(8)
                put(state, 0, WRAP_CONTENT, 1f)
                put(timer, WRAP_CONTENT)
            })
            gap(10)
            put(details.apply {
                visibility = View.GONE
                card {
                    gravity = Gravity.CENTER_HORIZONTAL
                    if (!small) put(icon(R.drawable.art_radio, null),dp(112),dp(84))
                    note("1   电脑连同一 Wi-Fi，打开网址")
                    put(address)
                    note("2   输入下面的连接码")
                    put(digits.apply { gravity = Gravity.CENTER })
                    put(received.apply { gravity = Gravity.CENTER; pad(0, 10) })
                }
                note("可拖入多个文件或整张专辑。仅限可信网络，HTTP 明文传输。离开此页即关闭。")
            })
            put(reconnect.apply { visibility = View.GONE; action("重新连接", true, retry) })
            action("关闭传歌", onClick = back)
        }
    }

    fun render(status: ParentTransfer.Status) {
        state.text = status.text
        val link = status.link
        body.keepScreenOn = link != null
        details.visibility = if (link == null) View.GONE else View.VISIBLE
        reconnect.visibility = if (link == null) View.VISIBLE else View.GONE
        timer.text = if (link == null) "" else "%d:%02d".format(status.seconds / 60, status.seconds % 60)
        if (link == null) return
        received.text = "本次已接收 ${status.received} 首"
        if (shown) return
        shown = true
        address.text = link.address
        link.code.forEachIndexed { index, digit ->
            if (index > 0) digits.gap(7)
            digits.put(label(digit.toString(), if (small) 24 else 30, ink, true).apply {
                gravity = Gravity.CENTER
                background = shape(0xffffefca.toInt(), 12)
            }, dp(if (small) 36 else 48), dp(if (small) 43 else 56))
        }
    }
}
