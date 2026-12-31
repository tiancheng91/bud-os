package net.appsvc.bud.voice

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.SystemClock

/** 24 kHz mono PCM16. Backpressure stays on the Go callback thread, never on the UI. */
internal class VoiceOutput(private val started:(Long)->Unit = {}) {
    private var speed=1f
    private var reply=false
    @Synchronized fun shortReply(id: Long) {
        if (id == turn && track == null) reply=true
    }
    private var drainStart=0L
    private var drainHead=0
    private val envelope=SpeechEnvelope()
    @Synchronized fun level():Float {
        val t=track ?: return 0f
        val pos=if(drainStart==0L)t.playbackHeadPosition
            else drainHead+((SystemClock.elapsedRealtime()-drainStart)*24*speed).toInt()
        return envelope.at(pos)
    }
    @Synchronized fun gain(value:Float){
        volume=value.coerceIn(0f,1f)
        track?.setVolume(volume)
    }
    private var turn = -1L
    private var track: AudioTrack? = null
    private var frames = 0
    private var volume = 0f

    @Synchronized fun start(id: Long, gain: Float) {
        stop()
        reply = false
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
        speed=if(reply) 1f else runCatching{
            t.playbackParams=android.media.PlaybackParams().allowDefaults().setPitch(1f).setSpeed(.9f)
            t.playbackParams.speed.takeIf{it>0f} ?: .9f
        }.getOrDefault(1f)
        t.play()
        return t
    }

    @Volatile private var gate:java.util.concurrent.CountDownLatch?=null
    @Synchronized fun pauseStream(){
        if(gate!=null)return
        gate=java.util.concurrent.CountDownLatch(1)
        runCatching { track?.pause() }
    }
    @Synchronized fun resumeStream(){
        runCatching { track?.play() }
        gate?.countDown()
        gate=null
    }
    fun write(id: Long, bytes: ByteArray) {
        var offset = 0
        var deadline = SystemClock.elapsedRealtime() + 3000
        while (offset < bytes.size) {
            gate?.let { it.await();deadline=SystemClock.elapsedRealtime()+3000 }
            val n = synchronized(this) {
                if(gate!=null)return@synchronized 0
                if (turn != id) return
                val t = track ?: open()
                t.write(bytes, offset, bytes.size-offset, AudioTrack.WRITE_NON_BLOCKING)
                    .also { n ->
                        if(n>0){
                            envelope.append(bytes,offset,n)
                            if(frames==0)started(id)
                            frames+=n/2
                        }
                    }
            }
            check(n >= 0 && SystemClock.elapsedRealtime() < deadline)
            if (n == 0) SystemClock.sleep(10) else {offset+=n;deadline=SystemClock.elapsedRealtime()+3000}
        }
    }

    // Called synchronously by Go before it requests another TTS segment.
    // Allow one output period for devices whose playback head advances in bursts.
    fun awaitPlayback(id: Long): Boolean {
        var deadline = SystemClock.elapsedRealtime() + 3000
        while (true) {
            gate?.let { it.await(); deadline=SystemClock.elapsedRealtime()+3000 }
            val left = synchronized(this) {
                if (id != turn) return false
                val audio = track ?: return false
                frames - audio.playbackHeadPosition
            }
            if (left <= 480) return true
            if (SystemClock.elapsedRealtime() >= deadline) return false
            SystemClock.sleep((left / 24L).coerceIn(10L, 40L))
        }
    }

    // A final short sentence may not fill a hardware buffer. A streaming stop
    // plays the pending samples. Wait before re-opening VAD to avoid self-echo.
    @Synchronized fun finish(id: Long): Long {
        if (turn != id) return 0L
        val t = track ?: return 0L
        drainHead=t.playbackHeadPosition
        drainStart=SystemClock.elapsedRealtime()
        val pending = (frames - drainHead).coerceAtLeast(0)
        t.stop()
        return (pending*1000.0/(24000*speed)).toLong()+180
    }

    @Synchronized fun stop() {
        turn = -1
        gate?.countDown()
        gate=null
        drainStart=0L
        envelope.clear()
        track?.let {
            runCatching { it.pause(); it.flush() }
            it.release()
        }
        track = null
        frames = 0
    }
}
