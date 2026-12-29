package net.appsvc.bud

/** The parent gate is handled before this resolver. Audio does not enter idle. */
internal object D10Screens {
    fun resolve(page: String, restricted: Boolean, asleep: Boolean, idle: Boolean,
                animation: Boolean, story: Boolean, lesson: Boolean, cloud: Boolean,
                chat: Boolean, inlineVoice: Boolean): String = when {
        restricted -> "rest"
        asleep -> "sleep"
        idle -> if (animation) "quiet" else "dark"
        story -> "story"
        lesson -> "lesson"
        cloud -> "narration"
        chat && !(inlineVoice && supportsVoice(page)) -> "chat"
        else -> page
    }

    fun supportsVoice(page: String) = page == "HOME" || page == "PLAYER"
}

/** Only foreground Quiet owns this deadline. A running track is not a conversation. */
internal class QuietTimer {
    var deadline = 0L
        private set

    fun reset() { deadline = 0L }

    fun screen(requested: String, voice: Boolean, now: Long): String {
        if (requested != "quiet" || voice) {
            reset()
            return requested
        }
        if (deadline == 0L) deadline = now + 10_000L
        return if (now >= deadline) "dark" else "quiet"
    }
}

/** An explicit duration always wins. Automatic playback includes gaps between tracks. */
internal fun sleepMinutes(selected: Int?, playback: Boolean, lowBattery: Boolean = false): Int =
    selected?.coerceIn(1, 120) ?: when {
        playback -> 15
        lowBattery -> 2
        else -> 5
    }

internal fun lowUnplugged(level: Int, scale: Int, plugged: Int): Boolean =
    plugged == 0 && scale > 0 && level in 0..(scale / 10)

internal fun criticalBattery(level: Int, scale: Int, plugged: Int, guarded: Boolean): Boolean =
    when {
        plugged > 0 -> false
        plugged < 0 || scale <= 0 || level !in 0..scale -> guarded
        else -> level.toLong() * 100 <= scale.toLong() * (if (guarded) 7 else 5)
    }

internal fun parkRecorder(buttonOnly: Boolean, media: Boolean, command: Boolean,
                          manualStart: Boolean): Boolean =
    buttonOnly && media && !command && !manualStart
