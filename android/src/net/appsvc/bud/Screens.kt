package net.appsvc.bud

/** The parent gate is handled before this resolver. Audio does not enter idle. */
internal enum class Talk { HOME, CHAT, QUIET }

internal object Screens {
    fun inline(revealed: Boolean, dimmed: Boolean, page: String) =
        revealed && !dimmed && supportsVoice(page)

    fun talk(asleep: Boolean, onContent: Boolean, animation: Boolean): Talk = when {
        asleep -> Talk.HOME
        onContent -> Talk.CHAT
        animation -> Talk.QUIET
        else -> Talk.HOME
    }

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

    fun supportsVoice(page: String) = when (page) {
        "HOME", "PLAYER", "LIBRARY", "LEARNING", "lesson", "story", "narration" -> true
        else -> false
    }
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
