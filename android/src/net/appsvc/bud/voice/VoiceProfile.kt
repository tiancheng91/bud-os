package net.appsvc.bud.voice

import android.content.Context
import net.appsvc.bud.access.window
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
    const val CONTEXT = "chatContext"
    val modes = listOf("off","short","auto","long")
    fun mode(prefs: SharedPreferences) = prefs.getString(CONTEXT, null)?.takeIf { it in modes } ?: "auto"
    const val CHEERFUL = "cheerfulReplies"
    const val ONLINE = "onlineVoice"
    const val CLOUD = "media.4"
    private const val LEGACY_READER = "useMiniMax"

    fun migrate(prefs: SharedPreferences) {
        if (prefs.contains("cloudStories")) prefs.edit().remove("cloudStories").apply()
        if (!prefs.contains(LEGACY_READER)) return
        val update = prefs.edit().remove(LEGACY_READER)
        if (prefs.getBoolean(LEGACY_READER, false)) update.putBoolean(ONLINE, false)
        update.apply()
    }

    fun open(context: Context, callback: Callback) = authorized(context, callback, ONLINE)
    fun openPlanner(context: Context, callback: Callback) =
        authorized(context, callback, net.appsvc.bud.learning.LearningPrefs.AI)
    fun openLesson(context: Context, callback: Callback) =
        authorized(context, callback, net.appsvc.bud.learning.LearningPrefs.VOICE)
    fun openStory(context: Context, callback: Callback) = authorized(context, callback, CLOUD)

    fun band(prefs: SharedPreferences) = ChildAge.band(ChildAge.months(prefs.getString(ChildAge.KEY, null)))

    private fun authorized(context: Context, callback: Callback, grant: String): Engine {
        val prefs = context.getSharedPreferences("bud", Context.MODE_PRIVATE)
        check(prefs.window().allows(java.util.Calendar.getInstance()))
        check(prefs.getBoolean(grant, false) && !prefs.getBoolean(LEGACY_READER, false))
        val profile = context.assets.open("deepseek.yaml").bufferedReader().use { it.readText() }
        val stage = Stage.read(prefs)
        val enabled = Skill.entries.filter { it.enabled(prefs) }.map { it.id }.toMutableList()
        if (prefs.getBoolean(CLOUD, false)) enabled.add("storybook")
        return ParentKey(context).withKey { Mobile.openVoice(profile, it, stage.id, callback) }.also {
            try {
                if (callback is mobile.PlaybackGate) it.setPlaybackGate(callback)
                it.setContextMode(mode(prefs))
                it.setUsageSink(UsageLog.get(context))
                it.setSkills(band(prefs), enabled.joinToString(","))
                it.setReplyStyle(prefs.getBoolean(CHEERFUL,true),true)
            }
            catch (e: Exception) { it.close(); throw e }
        }
    }
}

internal enum class Skill(val id: String, val title: String, val defaultOn: Boolean = true) {
    WHY("why", "十万个为什么"),
    SPEAK("speak", "学说话"),
    ENGLISH("english", "英语启蒙"),
    CLOCK("clock", "时间与日期"),
    CALCULATOR("calculator", "计算器"),
    REMINDER("reminder", "定时提醒", false);

    val key get() = "skill.$id"
    fun enabled(prefs: SharedPreferences) = prefs.getBoolean(key, defaultOn)
}
