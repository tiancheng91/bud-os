package net.appsvc.bud.power

import android.app.admin.DeviceAdminReceiver
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent

/** The only admin policy requested is force-lock. Never enroll automatically. */
class BudAdmin : DeviceAdminReceiver() {
    override fun onDisabled(context:Context, intent:Intent) {
        context.getSharedPreferences("bud",0).edit().remove("lockScreen").apply()
    }

    companion object {
        fun requestLock(context:Context):Boolean = runCatching {
            val manager=context.getSystemService(DevicePolicyManager::class.java)
            if(!manager.isAdminActive(ComponentName(context,BudAdmin::class.java)))return false
            manager.lockNow()
            true
        }.getOrDefault(false)
    }
}
