package net.appsvc.bud.voice

import android.content.Context
import mobile.Callback
import mobile.Engine
import mobile.Mobile
import net.appsvc.bud.parent.Credential
import net.appsvc.bud.parent.ParentKey

/** Keys alone never authorize transmission, including after an upgrade. */
internal object VoiceProfile {
    const val ONLINE = "onlineVoice"
    const val MINIMAX = "useMiniMax"
    fun open(context: Context, callback: Callback): Engine {
        val prefs = context.getSharedPreferences("bud", Context.MODE_PRIVATE)
        check(prefs.getBoolean(ONLINE, false))
        val mini = prefs.getBoolean(MINIMAX, false)
        val path = if (mini) "deepseek-minimax.yaml" else "deepseek.yaml"
        val profile = context.assets.open(path).bufferedReader().use { it.readText() }
        return ParentKey(context).withKey { deep ->
            if (mini) ParentKey(context, Credential.MINIMAX).withKey {
                Mobile.openVoice(profile, deep, it, callback)
            } else Mobile.openVoice(profile, deep, byteArrayOf(), callback)
        }
    }
}
