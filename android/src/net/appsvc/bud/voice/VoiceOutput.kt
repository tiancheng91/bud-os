package net.appsvc.bud.voice

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.SystemClock

/** 24 kHz mono PCM16. Backpressure stays on the Go callback thread, never on the UI. */
internal class VoiceOutput {
    private var turn = -1L
    private var track: AudioTrack? = null
    private var frames = 0
    private var volume = 0f

    @Synchronized fun start(id: Long, gain: Float) {
        stop()
        turn = id
        volume = gain.coerceIn(0f,1f)
    }

    private fun open(): AudioTrack {
        val mono = AudioFormat.CHANNEL_OUT_MONO
        val pcm = AudioFormat.ENCODING_PCM_16BIT
        val min = AudioTrack.getMinBufferSize(24000, mono, pcm)
        check(min > 0)
        val t = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(24000).setChannelMask(mono).setEncoding(pcm).build())
            .setTransferMode(AudioTrack.MODE_STREAM).setBufferSizeInBytes(maxOf(min, 7680)).build()
        track = t
        t.setVolume(volume)
        t.play()
        return t
    }

    fun write(id: Long, bytes: ByteArray) {
        var offset = 0
        val deadline = SystemClock.elapsedRealtime() + 3000
        while (offset < bytes.size) {
            val n = synchronized(this) {
                if (turn != id) return
                val t = track ?: open()
                t.write(bytes, offset, bytes.size-offset, AudioTrack.WRITE_NON_BLOCKING)
                    .also { if (it > 0) frames += it/2 }
            }
            check(n >= 0 && SystemClock.elapsedRealtime() < deadline)
            if (n == 0) SystemClock.sleep(10) else offset += n
        }
    }

    // A final short sentence may not fill a hardware buffer. A streaming stop
    // plays the pending samples. Wait before re-opening VAD to avoid self-echo.
    @Synchronized fun finish(id: Long): Long {
        if (turn != id) return 0L
        val t = track ?: return 0L
        val pending = (frames - t.playbackHeadPosition).coerceAtLeast(0)
        t.stop()
        return pending * 1000L / 24000 + 180
    }

    @Synchronized fun stop() {
        turn = -1
        track?.let {
            runCatching { it.pause(); it.flush() }
            it.release()
        }
        track = null
        frames = 0
    }
}
