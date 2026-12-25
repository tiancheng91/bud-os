package net.appsvc.bud.voice

import java.util.Calendar
import java.util.GregorianCalendar
import java.util.Locale

/** Calendar months in local time. A month ends on its last available day. */
internal object ChildAge {
    const val KEY = "childBirthday"
    fun format(year: Int, month: Int, day: Int) = String.format(Locale.US, "%04d-%02d-%02d", year, month, day)

    fun months(date: String?, today: Calendar = Calendar.getInstance()): Int? {
        if (date == null || !date.matches(Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}"))) return null
        val (year, month, day) = date.split("-").map { it.toInt() }
        val birth = GregorianCalendar().apply {
            clear()
            isLenient = false
            set(year, month - 1, day, 12, 0)
        }
        if (runCatching { birth.timeInMillis }.isFailure) return null
        val elapsed = (today[Calendar.YEAR] - year) * 12 + today[Calendar.MONTH] + 1 - month
        val anniversary = minOf(day, today.getActualMaximum(Calendar.DAY_OF_MONTH))
        return (elapsed - if (today[Calendar.DAY_OF_MONTH] < anniversary) 1 else 0).takeIf { it >= 0 }
    }

    fun band(months: Int?) = when {
        months == null -> ""
        months < 12 -> "baby"
        months < 24 -> "words"
        months < 36 -> "phrases"
        months < 60 -> "curious"
        else -> "older"
    }

    fun label(months: Int?) = when {
        months == null -> "未设置"
        months == 0 -> "未满月"
        months < 12 -> "${months} 个月"
        months % 12 == 0 -> "${months / 12} 岁"
        else -> "${months / 12} 岁 ${months % 12} 个月"
    }
}
