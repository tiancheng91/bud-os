package net.appsvc.bud.voice

import android.content.Context
import android.content.SharedPreferences
import mobile.Callback
import mobile.Engine
import mobile.Mobile
import net.appsvc.bud.parent.ParentKey

internal enum class Stage(val id:String, val title:String, val hint:String) {
    LISTEN("listen", "听儿歌", "家长选歌为主。芽芽用轻柔的声音和有节奏的重复陪宝宝听。"),
    SPEAK("speak", "学说话", "把孩子说的词接成小短句，轻轻重复，不催着跟读。"),
    EXPLORE("explore", "爱探索", "接着孩子的发现聊，用身边的例子讲清楚为什么。");

    companion object {
        const val KEY = "companionStage"
        fun read(prefs: SharedPreferences) = entries.firstOrNull { it.id == prefs.getString(KEY,null) } ?: LISTEN
    }
}

/** Voice input and topic-only story generation require separate parental consent. */
internal object VoiceProfile {
    const val ONLINE = "onlineVoice"
    const val CLOUD = "cloudStories"
    private const val LEGACY_READER = "useMiniMax"

    fun migrate(prefs: SharedPreferences) {
        if (!prefs.contains(LEGACY_READER)) return
        val update = prefs.edit().remove(LEGACY_READER)
        if (prefs.getBoolean(LEGACY_READER, false)) update.putBoolean(ONLINE, false)
        update.apply()
    }

    fun open(context: Context, callback: Callback) = authorized(context, callback, ONLINE)
    fun openStory(context: Context, callback: Callback) = authorized(context, callback, CLOUD)

    private fun authorized(context: Context, callback: Callback, grant: String): Engine {
        val prefs = context.getSharedPreferences("bud", Context.MODE_PRIVATE)
        check(prefs.getBoolean(grant, false) && !prefs.getBoolean(LEGACY_READER, false))
        val profile = context.assets.open("deepseek.yaml").bufferedReader().use { it.readText() }
        val stage = Stage.read(prefs)
        return ParentKey(context).withKey { Mobile.openVoice(profile, it, stage.id, callback) }
    }
}
