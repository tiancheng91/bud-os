package net.appsvc.bud.ui.parent

import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.widget.ImageView
import android.widget.LinearLayout
import java.security.MessageDigest
import java.util.concurrent.Executors
import mobile.KeySetup
import mobile.Mobile
import net.appsvc.bud.Home
import net.appsvc.bud.Session
import net.appsvc.bud.parent.wifiAddress
import net.appsvc.bud.ui.parent.ParentPanel.Page

internal class WifiKeyPage(home: Home, private val session: Session, private val panel: ParentPanel) :
    ParentViews(home) {
    private val handler = Handler(Looper.getMainLooper())
    private val deadline = SystemClock.elapsedRealtime() + 300_000L
    private var server: KeySetup? = null
    private var pending: ByteArray? = null
    private var closed = false

    fun close() {
        closed = true
        handler.removeCallbacksAndMessages(null)
        pending?.fill(0)
        pending = null
        server?.let { it.close() }
        server = null
    }

    private fun end(message: String) {
        if (closed) return
        close()
        toast(message)
        panel.show(Page.KEY)
    }

    fun start(body: LinearLayout, save: (ByteArray) -> Unit): Unit = with(body) {
        val ip = home.wifiAddress() ?: return end("请先连接家庭 Wi-Fi")
        removeAllViews()
        note("正在开启临时配置…")
        action("取消") { panel.show(Page.KEY) }
        worker.execute {
            var opened: KeySetup? = null
            try {
                val m = Mobile.openKeySetup(ip)
                opened = m
                val png = m.qrImage()
                val bitmap = checkNotNull(BitmapFactory.decodeByteArray(png, 0, png.size))
                home.runOnUiThread {
                    if (closed) {
                        m.close()
                        return@runOnUiThread
                    }
                    server = m
                    removeAllViews()
                    note("请使用可信的家庭 Wi-Fi。手机扫码或在电脑浏览器输入下方地址。")
                    put(ImageView(home).apply {
                        setImageBitmap(bitmap)
                        contentDescription = "配置地址二维码"
                        scaleType = ImageView.ScaleType.FIT_CENTER
                    }, h = dp(212))
                    put(label(m.address(), font, green, true).apply { gravity = Gravity.CENTER })
                    put(label("配对码  " + m.code(), font+6, ink, true).apply {
                        gravity = Gravity.CENTER
                        pad(6)
                    })
                    val remaining = label("", font-2, muted).apply { gravity = Gravity.CENTER }
                    put(remaining)
                    action("关闭配置") { panel.show(Page.KEY) }
                    fun valid() = !closed && SystemClock.elapsedRealtime() < deadline &&
                        !session.asleep && m.active() && home.wifiAddress() == ip
                    handler.post(object : Runnable {
                        override fun run() {
                            if (!valid()) return end("配置已关闭，请重新开启")
                            remaining.text = "剩余 ${(deadline-SystemClock.elapsedRealtime()+999)/1000} 秒"
                            if (pending == null) {
                                val received: ByteArray? = m.take()
                                if (received != null && received.isNotEmpty()) {
                                    pending = received
                                    val receipt = MessageDigest.getInstance("SHA-512").digest(received)
                                        .take(4).joinToString("") { "%02x".format(it) }
                                    removeAllViews()
                                    note("收到新密钥，请与浏览器核对。保存后按在线对话开关生效，其他在线功能需重新授权。")
                                    put(label("核对码  $receipt", font+5, green, true).apply { pad(8) })
                                    put(remaining)
                                    action("确认保存", true) {
                                        if (!valid()) return@action end("配置已过期")
                                        val bytes = pending ?: return@action
                                        pending = null
                                        close()
                                        removeAllViews()
                                        note("正在保存…")
                                        save(bytes)
                                    }
                                    action("取消并关闭") { panel.show(Page.KEY) }
                                }
                            }
                            handler.postDelayed(this, 1000)
                        }
                    })
                }
            } catch (_: Exception) {
                opened?.close()
                handler.post { end("无法开启配置，请检查 Wi-Fi") }
            }
        }
    }

    private companion object {
        val worker = Executors.newSingleThreadExecutor()
    }
}
