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
