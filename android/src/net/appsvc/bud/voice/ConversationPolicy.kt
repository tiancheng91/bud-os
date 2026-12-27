package net.appsvc.bud.voice

internal enum class Phase { STANDBY, COMMAND, PROCESSING, TALK, HANDOFF, FOLLOW, NOTICE }

internal object ConversationPolicy {
    // Deadlines apply to speech onset. Never submit a truncated sentence.
    fun expired(now:Long, deadline:Long, heard:Boolean):Boolean = !heard && now>=deadline

    fun minSpeechMs(follow: Boolean, afterWake: Boolean, afterReply: Boolean): Int = when {
        afterReply -> 400
        follow || afterWake -> 240
        else -> 160
    }

    // TEN VAD segments may contain padding. Count active 20 ms blocks only
    // in fresh samples, before joining any pre-keyword audio. Remove DC offset.
    fun hasSpeechBody(samples: FloatArray, minMs: Int = 160): Boolean {
        val required = (minMs + 19) / 20
        val block = 320
        var active = 0
        var start = 0
        while (start + block <= samples.size) {
            var sum = 0.0
            var power = 0.0
            for (i in start until start + block) {
                val v = samples[i].toDouble()
                sum += v
                power += v * v
            }
            val variance = (power - sum * sum / block) / block
            if (variance >= 0.002 * 0.002) active++
            if (active >= required) return true
            start += block
        }
        return false
    }

    fun waitSeconds(config:Int, op:String):Int {
        if(config<=0)return 0
        return when(op) {
            "volume","quieter","louder","next","prev","pause","repeat","resume" -> minOf(config,4)
            "play_category","recommend","play_match" -> minOf(config,5)
            else -> config.coerceAtMost(10)
        }
    }
}
