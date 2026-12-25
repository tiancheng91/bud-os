package net.appsvc.bud.ui.parent

import net.appsvc.bud.Home
import net.appsvc.bud.R
import net.appsvc.bud.ui.Viewport

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.InputFilter
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.*

/** View primitives shared by the full-screen parent pages. Dimensions are dp, labels are sp. */
internal open class ParentViews(protected val home: Home) {
    protected val ink = Color.parseColor("#183e38")
    protected val muted = Color.parseColor("#536e66")
    protected val green = Color.parseColor("#19644f")
    protected val viewport = home.resources.displayMetrics.let { metrics ->
        val content: View = home.findViewById(android.R.id.content)
        Viewport(content.width.takeIf { it > 0 } ?: metrics.widthPixels,
            content.height.takeIf { it > 0 } ?: metrics.heightPixels, metrics.density)
    }
    protected val small = viewport.compact
    protected val margin = if (small) 10 else 18
    protected val font = if (small) 15 else 16

    protected fun dp(n: Int) = viewport.dp(n)
    protected fun shape(color: Int, radius: Int = 18) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
    }
    protected fun View.pad(x: Int, y: Int = x) = setPadding(dp(x), dp(y), dp(x), dp(y))
    protected fun View.click(action: () -> Unit) {
        if (!home.getSharedPreferences("bud", 0).getBoolean("reduceMotion", false))
            foreground = RippleDrawable(ColorStateList.valueOf(0x252d7863), null, shape(Color.WHITE))
        isFocusable = true
        setOnClickListener { action() }
    }
    protected fun label(value: String, size: Int = font, color: Int = ink, bold: Boolean = false) =
        TextView(home).apply {
            text = value
            val scale = resources.configuration.fontScale.coerceIn(.9f, 1.24f)
            setTextSize(TypedValue.COMPLEX_UNIT_PX, size * viewport.unit * scale)
            setTextColor(color)
            gravity = Gravity.CENTER_VERTICAL
            paint.isFakeBoldText = bold
            includeFontPadding = false
        }
    protected fun line(horizontal: Boolean = false) = LinearLayout(home).apply {
        orientation = if (horizontal) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        gravity = Gravity.CENTER_VERTICAL
    }
    protected fun LinearLayout.put(view: View, w: Int = MATCH_PARENT, h: Int = WRAP_CONTENT, weight: Float = 0f) =
        addView(view, LinearLayout.LayoutParams(w, h, weight))
    protected fun LinearLayout.gap(n: Int) = put(Space(home), dp(n), dp(n))
    protected fun icon(res: Int, tint: Int? = green) = ImageView(home).apply {
        setImageResource(res)
        if (tint != null) setColorFilter(tint)
        scaleType = ImageView.ScaleType.FIT_CENTER
    }

    protected fun LinearLayout.action(title: String, solid: Boolean = false, onClick: () -> Unit) {
        gap(6)
        put(label(title, font, if (solid) Color.WHITE else green, true).apply {
            gravity = Gravity.CENTER
            minHeight = dp(48)
            pad(8, 9)
            if (solid) background = shape(green, 24)
            click(onClick)
        })
    }
    protected fun LinearLayout.note(title: String) {
        put(label(title, font - 2, muted).apply { pad(5, 9) })
    }
    protected fun LinearLayout.card(content: LinearLayout.() -> Unit) {
        put(line().apply {
            background = shape(Color.WHITE)
            pad(if (small) 8 else 12, 2)
            content()
        })
        gap(10)
    }
    protected fun LinearLayout.field(title: String, initial: String = "", limit: Int = 128): EditText {
        note(title)
        return EditText(home).also {
            it.setSingleLine()
            it.setTextColor(ink)
            it.isSaveEnabled = false
            it.filters = arrayOf(InputFilter.LengthFilter(limit))
            it.setText(initial)
            it.contentDescription = title
            it.textSize = 16f
            it.minHeight = dp(48)
            put(it)
        }
    }

    protected fun LinearLayout.item(
        id: Int, title: String, value: String = "", checked: Boolean? = null,
        enabled: Boolean = true, select: () -> Unit
    ) {
        if (childCount > 0) put(View(home).apply { setBackgroundColor(0xffedf1ed.toInt()) }, h = 1)
        put(line(true).apply {
            val palette = when (id) {
                R.drawable.u_headphones, R.drawable.u_sun -> "#fff0ce" to "#a76212"
                R.drawable.u_book, R.drawable.u_moon, R.drawable.u_lock -> "#eee9ff" to "#7550aa"
                R.drawable.u_wifi, R.drawable.u_settings -> "#e1f0ff" to "#396a9a"
                R.drawable.u_folder, R.drawable.u_upload -> "#ffe9e0" to "#b7553c"
                else -> "#dff5e9" to "#186d59"
            }
            val side = dp(if (small) 28 else 34)
            minimumHeight = dp(if (small) 54 else 62)
            pad(0, 6)
            put(icon(id, Color.parseColor(palette.second)).apply {
                pad(if (small) 5 else 7)
                background = shape(Color.parseColor(palette.first), 11)
            }, side, side)
            gap(if (small) 7 else 10)
            val stack = value.isNotEmpty() && (title.length + value.length > if (small) 10 else 14)
            put(line().apply {
                put(label(title, bold = true))
                if (stack) put(label(value, font - 2, muted))
            }, 0, WRAP_CONTENT, 1f)
            if (checked != null) {
                val toggle = Switch(home).apply {
                    isChecked = checked
                    isClickable = false
                    isFocusable = false
                    isEnabled = enabled
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
                    trackTintList = ColorStateList(states, intArrayOf(0xff73c5a4.toInt(), 0xffcdd7d2.toInt()))
                    thumbTintList = ColorStateList(states, intArrayOf(green, 0xfffafcfb.toInt()))
                }
                put(toggle, WRAP_CONTENT)
                contentDescription = title + if (checked) "，已开启" else "，已关闭"
            } else {
                if (!stack && value.isNotEmpty()) put(label(value, font - 2, muted), WRAP_CONTENT)
                put(icon(R.drawable.u_right, 0xff82958d.toInt()), dp(20), dp(20))
            }
            if (enabled) click(select) else alpha = .5f
        })
    }
}
