package net.appsvc.bud.playback

import android.media.AudioManager
import android.media.AudioManager.STREAM_MUSIC

/** The system owns media volume, mute and route changes. Never cache an index. */
internal class VolumeController(private val audio: AudioManager, private val childCap: Int) {
    private val max get() = audio.getStreamMaxVolume(STREAM_MUSIC)
    val adjustable get() = !audio.isVolumeFixed && max > 0
    val percent get() = VolumeScale.percent(audio.getStreamVolume(STREAM_MUSIC), max)

    fun change(action: String, value: Int = -1, show: Boolean = false, parent: Boolean = false): Int? {
        if (!adjustable) return null
        val flags = if (show) AudioManager.FLAG_SHOW_UI else 0
        val current = audio.getStreamVolume(STREAM_MUSIC)
        val limit = if (parent) max else max * childCap.coerceIn(0,100) / 100
        return runCatching {
            when (action) {
                "mute" -> audio.adjustStreamVolume(STREAM_MUSIC,AudioManager.ADJUST_MUTE,flags)
                "unmute" -> {
                    // System unmute could recall a loud level from another app.
                    if (audio.isStreamMute(STREAM_MUSIC) || current==0)
                        audio.setStreamVolume(STREAM_MUSIC,minOf(1,limit),flags)
                }
                else -> {
                    val requested = when (action) {
                        "up" -> current+1
                        "down" -> current-1
                        "set" -> if (value in 0..100) VolumeScale.index(value,max,100) else return null
                        else -> return null
                    }
                    val step = VolumeScale.limit(current, requested, limit)
                    audio.setStreamVolume(STREAM_MUSIC,step,flags)
                }
            }
            percent
        }.getOrNull()
    }
}
