package net.appsvc.bud.learning

import java.security.MessageDigest

/** Matches sync_course_tts.py exactly, including punctuation and mixed-language text. */
internal object CourseAudio {
    private const val HEX="0123456789abcdef"
    fun path(text:String):String {
        val digest=MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        return buildString {
            append("course_voice/")
            for (b in digest) {
                val n=b.toInt() and 255
                append(HEX[n ushr 4])
                append(HEX[n and 15])
            }
            append(".opus")
        }
    }
}
