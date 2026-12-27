package net.appsvc.bud.access

import java.util.Calendar
import java.util.Locale

/** Minutes of local wall time. The end is exclusive, including across midnight. */
internal data class PlayWindow(val start: Int = 420, val end: Int = 1200, val enabled: Boolean = true) {
    init { require(start in 0..1439 && end in 0..1439 && start != end) }

    fun allows(minute: Int): Boolean = !enabled || if (start < end) minute in start until end
        else minute >= start || minute < end

    fun allows(now: Calendar): Boolean = allows(now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE))

    // Re-evaluate on clock and timezone changes instead of repeating a 24-hour alarm.
    fun next(now: Calendar): Long {
        val minute = if (allows(now)) end else start
        val at = now.clone() as Calendar
        at.set(Calendar.HOUR_OF_DAY, minute / 60)
        at.set(Calendar.MINUTE, minute % 60)
        at.set(Calendar.SECOND, 0)
        at.set(Calendar.MILLISECOND, 0)
        if (!at.after(now)) at.add(Calendar.DATE, 1)
        return at.timeInMillis
    }

    val label get() = if (!enabled) "全天可用" else format(start) + " – " + (if (end < start) "次日 " else "") + format(end)

    companion object {
        fun format(value: Int) = String.format(Locale.ROOT, "%02d:%02d", value / 60, value % 60)
    }
}

internal data class MediaAccess(
    val kids: Boolean = true, val music: Boolean = true,
    val stories: Boolean = true, val lessons: Boolean = true, val cloud: Boolean = false
) {
    fun allows(category: Int) = when (category) {
        0 -> kids
        1 -> music
        2 -> stories
        3 -> lessons
        4 -> cloud
        else -> false
    }
    val local get() = kids || music || stories
    val storyTitle get() = when {
        stories && cloud -> "故事"
        cloud -> "云故事"
        stories -> "本地故事"
        else -> ""
    }
    fun childSkill(skill: String) = lessons && (skill != "nursery" || kids)
    fun shelf(category: Int) = category in 0..2 &&
        (allows(category) || category == 2 && cloud)
}
