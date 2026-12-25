package net.appsvc.bud.voice

internal enum class Phase { STANDBY, COMMAND, PROCESSING, TALK, FOLLOW, NOTICE }

internal object ConversationPolicy {
    fun waitSeconds(config:Int, op:String, answer:String):Int {
        if(config<=0)return 0
        return when(op) {
            "volume","quieter","louder","next","prev","pause","repeat","resume" -> minOf(config,4)
            "play_category","recommend","play_match" -> minOf(config,5)
            else -> if(answer.trimEnd().lastOrNull() in listOf('?','？'))12 else config.coerceAtMost(20)
        }
    }
}
