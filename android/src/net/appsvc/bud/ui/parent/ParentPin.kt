package net.appsvc.bud.ui.parent

import net.appsvc.bud.Home
import net.appsvc.bud.R

import android.content.SharedPreferences
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.util.Base64
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.FrameLayout
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.Executors
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/** Preserve the stored salt:digest format, including the old variable-length PINs. */
internal class ParentPin(
    home: Home, private val prefs: SharedPreferences, change: Boolean,
    private val cancel: () -> Unit, private val unlocked: () -> Unit
) : ParentViews(home) {
    private val saved = if (change) null else prefs.getString("pin", null)
    private val digits = CharArray(8)
    private var used = 0
    private var first: CharArray? = null
    private var active = true
    private var busy = false
    private val caption = label("", if (small) 17 else 22, bold = true)
    private val status = label("", if (small) 13 else 15, muted)
    private val dots = line(true)
    private val submit = icon(R.drawable.u_check, Color.WHITE)
    private val reduce = prefs.getBoolean("reduceMotion", false)
    private val setting = if (change) "更改家长密码" else "设置家长密码"

    fun view(): View {
        val wide = viewport.wide
        val usableHeight = viewport.height / viewport.unit
        val usableWidth = viewport.width / viewport.unit
        val compact = usableHeight < 520
        val h = (usableHeight * if (wide) .90f else if (compact) .66f else .51f).toInt().coerceAtMost(392)
        val w = minOf((usableWidth * if (wide) .55f else .92f).toInt(), h, 342)
        val side = minOf(h / 4 - 5, w / 3 - 6).coerceIn(34, 82)
        val head = line().apply {
            gravity = Gravity.CENTER
            if (!compact || wide && usableHeight > 280) {
                val size = dp((usableHeight * .17f).toInt().coerceIn(54, 138))
                put(icon(R.drawable.art_bud, null), size, size)
                gap(8)
            }
            for (v in listOf(caption, status)) {
                v.gravity = Gravity.CENTER
                put(v)
                gap(if (compact) 4 else 9)
            }
            dots.gravity = Gravity.CENTER
            put(dots)
        }
        val keys = line()
        for (row in 0..3) {
            val strip = line(true)
            for (column in 0..2) {
                val n = row * 3 + column + 1
                val key = when (n) {
                    10 -> icon(R.drawable.u_delete).apply {
                        contentDescription = "退格"
                        pad(side / 4)
                        click { if (!busy && used > 0) { digits[--used] = ' '; update() } }
                    }
                    12 -> submit.apply {
                        contentDescription = "确定"
                        pad(side / 4)
                        click { verify() }
                    }
                    else -> {
                        val digit = (n % 11).toString()
                        label(digit, (side / 2).coerceIn(18, 26), ink, true).apply {
                            gravity = Gravity.CENTER
                            background = shape(Color.WHITE, side)
                            elevation = 0f
                            click { if (!busy && used < digits.size) { digits[used++] = digit[0]; update() } }
                        }
                    }
                }
                // The pressed state must stay inside each round key.
                if (!reduce) key.foreground = android.graphics.drawable.RippleDrawable(
                    android.content.res.ColorStateList.valueOf(0x1b19644f), null, shape(Color.WHITE,side))
                strip.put(FrameLayout(home).apply {
                    addView(key, FrameLayout.LayoutParams(dp(side), dp(side), Gravity.CENTER))
                }, 0, MATCH_PARENT, 1f)
            }
            keys.put(strip, MATCH_PARENT, 0, 1f)
        }
        val body = line(wide).apply {
            gravity = Gravity.CENTER
            if (wide) put(head, 0, MATCH_PARENT, 1f) else put(head, MATCH_PARENT, 0, 1f)
            put(keys, dp(w), dp(h))
            if (!wide) gap(if (compact) 7 else 28)
        }
        update()
        return FrameLayout(home).apply {
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0xffdff4e8.toInt(), 0xfffffaed.toInt()))
            addView(body, MATCH_PARENT, MATCH_PARENT)
            addView(icon(R.drawable.u_x).apply {
                contentDescription = "取消"
                pad(13)
                click(cancel)
            }, FrameLayout.LayoutParams(dp(48), dp(48), Gravity.TOP or Gravity.START))
        }
    }

    private fun update(message: String? = null) {
        caption.text = if (saved != null) "家长解锁" else if (first != null) "再次输入密码" else setting
        status.text = message ?: if (saved != null) "输入密码，点对勾确认" else "4 到 8 位数字，点对勾确认"
        status.setTextColor(if (message != null && !busy) 0xffb24c35.toInt() else muted)
        submit.background = shape(green, 50)
        submit.alpha = if (used >= 4 && !busy) 1f else .4f
        dots.removeAllViews()
        repeat(maxOf(4, used, first?.size ?: 0)) { i ->
            if (i > 0) dots.gap(if (small) 8 else 14)
            val side = dp(if (small) 12 else 15)
            dots.put(View(home).apply {
                background = shape(if (i < used) green else Color.TRANSPARENT, 20).apply { setStroke(dp(1).coerceAtLeast(1), green) }
            }, side, side)
        }
        if (!reduce && message != null && !busy) {
            dots.animate().translationX(dp(7).toFloat()).setDuration(75).withEndAction {
                dots.animate().translationX(0f).setDuration(95).start()
            }.start()
        }
    }

    private fun lockSeconds() = (prefs.getLong("pinUntil", 0) - System.currentTimeMillis() + 999) / 1000

    private fun verify() {
        if (busy || !active) return
        if (lockSeconds() > 0) return update("请在 ${lockSeconds()} 秒后重试")
        if (used < 4) return update("请至少输入 4 位")
        val entered = digits.copyOf(used)
        digits.fill(' ')
        used = 0
        if (saved == null && first == null) {
            first = entered
            return update()
        }
        if (saved == null && !entered.contentEquals(first)) {
            entered.fill(' ')
            first?.fill(' ')
            first = null
            return update("两次输入不同，请重新设置")
        }
        busy = true
        update("正在验证…")
        worker.execute {
            val result = runCatching { encode(entered) }
            entered.fill(' ')
            home.runOnUiThread {
                if (!active) return@runOnUiThread
                busy = false
                val code = result.getOrNull() ?: return@runOnUiThread update("暂时无法验证，请重试")
                if (saved != null && !MessageDigest.isEqual(code.toByteArray(), saved.toByteArray())) {
                    val n = prefs.getInt("pinFail", 0) + 1
                    prefs.edit().putInt("pinFail", n % 5)
                        .putLong("pinUntil", if (n >= 5) System.currentTimeMillis() + 60_000 else 0L).apply()
                    update(if (n >= 5) "请在 60 秒后重试" else "密码错误，剩余 ${5 - n} 次")
                } else {
                    prefs.edit().putString("pin", code).remove("pinUntil").remove("pinFail").apply()
                    close()
                    unlocked()
                }
            }
        }
    }

    private fun encode(chars: CharArray): String {
        val salt = if (saved == null) ByteArray(16).also { SecureRandom().nextBytes(it) }
            else Base64.decode(saved.substringBefore(':'), Base64.NO_WRAP)
        val spec = PBEKeySpec(chars, salt, 30000, 256)
        val digest = try { SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1").generateSecret(spec).encoded }
            finally { spec.clearPassword() }
        return Base64.encodeToString(salt, Base64.NO_WRAP) + ":" + Base64.encodeToString(digest, Base64.NO_WRAP)
    }

    fun close() {
        active = false
        digits.fill(' ')
        first?.fill(' ')
    }

    private companion object {
        val worker = Executors.newSingleThreadExecutor()
    }
}
