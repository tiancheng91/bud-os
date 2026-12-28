package net.appsvc.bud.learning

import android.content.SharedPreferences
import net.appsvc.bud.voice.ChildAge
import net.appsvc.bud.voice.Stage

/** Separate grants and curriculum choices from ordinary voice chat. */
internal object LearningPrefs {
    const val AI = "learning.ai"
    const val MEMORY = "learning.memory"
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

    fun familyMode(prefs: SharedPreferences): Boolean {
        val age = ChildAge.months(prefs.getString(ChildAge.KEY, null))
        val choice = if (prefs.contains(FamilyPlay.KEY)) prefs.getBoolean(FamilyPlay.KEY,false) else null
        // An unset birthday is not evidence that the child is eight months old.
        return (age != null || choice == true) && FamilyPlay.enabled(age ?: months(prefs),choice,FamilyPlay.weights.keys)
    }

    fun skillKey(skill: String) = "learning.skill.$skill"

    fun enabled(prefs: SharedPreferences): Set<String> {
        val defaults = Lessons.recommended(months(prefs))
        return Lessons.skills.keys.filterTo(linkedSetOf()) {
            prefs.getBoolean(skillKey(it), it in defaults)
        }
    }
}
