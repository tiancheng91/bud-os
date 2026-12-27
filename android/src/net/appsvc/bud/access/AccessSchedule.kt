@file:Suppress("DEPRECATION")
package net.appsvc.bud.access

import android.app.AlarmManager
import android.app.PendingIntent
import android.app.admin.DevicePolicyManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.wifi.WifiManager
import android.os.Build
import java.util.Calendar

internal fun SharedPreferences.window() = PlayWindow(
    getInt("access.start", 420), getInt("access.end", 1200), getBoolean("access.enabled", true)
)

internal fun SharedPreferences.mediaAccess() = MediaAccess(
    getBoolean("media.0", true), getBoolean("media.1", true),
    getBoolean("media.2", true), getBoolean("media.3", true), getBoolean("media.4", false)
)

internal object AccessSchedule {
    const val WIFI = "access.wifi"
    private const val RESTORE = "access.restoreWifi"
    private const val ACTIVE = "access.initialized"
    private const val ERROR = "access.wifiError"
    private const val BOUNDARY = "net.appsvc.bud.ACCESS_BOUNDARY"

    // All callbacks and ownership changes are serialized on the main looper.
    var listener: ((Boolean, Long?) -> Unit)? = null

    fun activate(context: Context) {
        context.getSharedPreferences("bud", 0).edit().putBoolean(ACTIVE, true).apply()
        reconcile(context)
    }

    fun canSwitch(c: Context): Boolean {
        if (Build.VERSION.SDK_INT < 29) return true
        val policy = c.getSystemService(DevicePolicyManager::class.java) ?: return false
        return policy.isDeviceOwnerApp(c.packageName) || policy.isProfileOwnerApp(c.packageName)
    }

    fun wifiNote(c: Context, prefs: SharedPreferences): String = when {
        !canSwitch(c) -> "系统不允许芽芽开关 Wi-Fi。休息时仍会停播、关麦并禁用儿童功能。"
        prefs.getBoolean(ERROR, false) -> "系统未接受 Wi-Fi 切换请求，请检查系统设置。"
        else -> "会影响整台设备。恢复使用时，只重新开启由芽芽关闭的 Wi-Fi。"
    }

    private fun wifi(c: Context, prefs: SharedPreferences, restricted: Boolean) {
        val off = restricted && prefs.getBoolean(WIFI, true)
        val restore = prefs.getBoolean(RESTORE, false)
        if (!off && !restore) return
        if (!canSwitch(c)) return
        val ok = runCatching {
            val manager = c.getSystemService(WifiManager::class.java) ?: return@runCatching false
            val state = manager.wifiState
            if (state == WifiManager.WIFI_STATE_UNKNOWN) return@runCatching false
            val on = state == WifiManager.WIFI_STATE_ENABLED || state == WifiManager.WIFI_STATE_ENABLING
            if (on == off && !manager.setWifiEnabled(!off)) return@runCatching false
            if (on == off || !off) prefs.edit().putBoolean(RESTORE, off).apply()
            true
        }.getOrDefault(false)
        if (prefs.getBoolean(ERROR, false) != !ok) prefs.edit().putBoolean(ERROR, !ok).apply()
    }

    fun reconcile(context: Context) {
        val c = context.applicationContext
        val prefs = c.getSharedPreferences("bud", 0)
        if (!prefs.getBoolean(ACTIVE, false)) return
        val now = Calendar.getInstance()
        val window = prefs.window()
        val restricted = !window.allows(now)
        val at = if (window.enabled) window.next(now) else null
        val alarms = c.getSystemService(AlarmManager::class.java)
        val token = PendingIntent.getBroadcast(c, 93, Intent(c, AccessReceiver::class.java).setAction(BOUNDARY),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        if (at == null) alarms.cancel(token)
        else {
            try {
                if (Build.VERSION.SDK_INT >= 31 && !alarms.canScheduleExactAlarms())
                    alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, token)
                else alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, token)
            } catch (_: SecurityException) {
                alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, token)
            }
        }
        wifi(c, prefs, restricted)
        listener?.invoke(restricted, at)
    }
}

class AccessReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == WifiManager.WIFI_STATE_CHANGED_ACTION &&
            intent.getIntExtra(WifiManager.EXTRA_WIFI_STATE, -1) != WifiManager.WIFI_STATE_ENABLED) return
        AccessSchedule.reconcile(context)
    }
}
