package net.appsvc.bud.voice

internal enum class Phase { STANDBY, COMMAND, PROCESSING, TALK, HANDOFF, FOLLOW, NOTICE }

internal object ConversationPolicy {
    // Deadlines apply to speech onset. Never submit a truncated sentence.
    fun expired(now:Long, deadline:Long, heard:Boolean):Boolean = !heard && now>=deadline

    fun waitSeconds(config:Int, op:String):Int {
        if(config<=0)return 0
        return when(op) {
            "volume","quieter","louder","next","prev","pause","repeat","resume" -> minOf(config,4)
            "play_category","recommend","play_match" -> minOf(config,5)
            else -> config.coerceAtMost(10)
        }
    }
}
