package net.appsvc.bud.learning

import android.content.SharedPreferences
import net.appsvc.bud.voice.ChildAge
import net.appsvc.bud.voice.Stage

/** Separate grants and curriculum choices from ordinary voice chat. */
internal object LearningPrefs {
    const val AI = "learning.ai"
    const val MEMORY = "learning.memory"
    const val LOCAL = "learning.bundledVoice"
    fun local(prefs:SharedPreferences) = prefs.getBoolean(LOCAL,true)
    fun audio(prefs:SharedPreferences) = local(prefs) || prefs.getBoolean(VOICE,false)
    const val VOICE = "learning.voice"
    const val MINUTES = "learning.minutes"
    const val TOPIC = "learning.topic"
    val durations = listOf(5, 10, 15)

    fun minutes(prefs: SharedPreferences) =
        prefs.getInt(MINUTES, 5).takeIf { it in durations } ?: 5

    fun topic(prefs: SharedPreferences) =
        prefs.getString(TOPIC, "").orEmpty().takeIf { it in Lessons.topics }.orEmpty()

    fun months(prefs: SharedPreferences): Int =
        ChildAge.months(prefs.getString(ChildAge.KEY, null)) ?: when (Stage.read(prefs)) {
            Stage.LISTEN -> 8
            Stage.SPEAK -> 18
            Stage.EXPLORE -> 36
        }

    const val STAGE = "learning.stage"
    fun stage(prefs:SharedPreferences): FamilyPlay.Stage? {
        val manual=prefs.getInt(STAGE,-1)
        if (manual>=0) return FamilyPlay.stages.find { it.start==manual }
        return FamilyPlay.stage(months(prefs))
    }

    fun familyMode(prefs: SharedPreferences): Boolean {
        val birthday=ChildAge.months(prefs.getString(ChildAge.KEY,null))
        return stage(prefs)!=null && prefs.getBoolean(FamilyPlay.KEY,
            birthday!=null || prefs.getInt(STAGE,-1)>=0)
    }

    fun skillKey(skill: String) = "learning.skill.$skill"

    fun enabled(prefs: SharedPreferences): Set<String> {
        if (familyMode(prefs)) return stage(prefs)!!.weights.keys.filterTo(linkedSetOf()) {
            prefs.getBoolean(skillKey(it),true)
        }
        val defaults = Lessons.recommended(months(prefs))
        return Lessons.skills.keys.filterTo(linkedSetOf()) {
            prefs.getBoolean(skillKey(it), it in defaults)
        }
    }
}
