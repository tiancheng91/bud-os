package net.appsvc.bud.voice

import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

/** Union of playback, interaction and recent browsing, measured in elapsed realtime. */
internal class ActiveTime {
    private var since = -1L
    private var wallAtStart = 0L
    private var browseUntil = 0L
    private var ongoing = false

    fun browse(now: Long) { browseUntil = now + 30_000 }
    fun stopBrowsing() { browseUntil = 0L }

    // Close the previous segment BEFORE applying the new input state.
    fun update(now: Long, wall: Long, active: Boolean, checkpoint: Boolean,
               write: (Long, Long) -> Unit): Long {
        val oldEnd = if (ongoing) Long.MAX_VALUE else deadline
        val next = active || browseUntil > now
        if (since >= 0 && (checkpoint || !next || oldEnd <= now || ongoing != active)) {
            val ms = minOf(now, oldEnd) - since
            if (ms > 0) write(wallAtStart, ms)
            since = -1
        }
        if (next && since < 0) {
            since = now
            wallAtStart = wall
        }
        ongoing = active
        deadline = browseUntil
        if (!next) return 0
        return minOf(since + 60_000, if (active) Long.MAX_VALUE else deadline).minus(now).coerceAtLeast(1)
    }
    private var deadline = 0L
}

internal fun splitHours(at: Long, ms: Long, zone: TimeZone, emit: (Long, Int, Long) -> Unit) {
    val c = Calendar.getInstance(zone, Locale.US)
    var start = at
    val end = at + ms
    while (start < end) {
        c.timeInMillis = start
        val hour = c.get(Calendar.HOUR_OF_DAY)
        val offset = c.get(Calendar.MINUTE)*60_000 + c.get(Calendar.SECOND)*1000 + c.get(Calendar.MILLISECOND)
        val part = minOf(end - start, 3_600_000L - offset)
        emit(start, hour, part)
        start += part
    }
}

// One token per explicit track selection, preserved when a paused player is rebuilt.
internal class PlayStart {
    private var counted = false
    fun firstStart(): Boolean {
        if (counted) return false
        counted = true
        return true
    }
}
