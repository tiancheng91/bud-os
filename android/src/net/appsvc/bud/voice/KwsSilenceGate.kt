package net.appsvc.bud.voice

import kotlin.math.sqrt

/** D10 only. One recorder thread writes these counters. No samples retained here. */
internal class KwsTrial(val enabled: Boolean) {
    @Volatile var frames = 0L
        private set
    @Volatile var skipped = 0L
        private set
    @Volatile var hits = 0L
        private set

    fun count(replay: Int) {
        frames++
        if (replay < 0) skipped++ else if (replay > 0) skipped -= replay
    }
    fun hit() { hits++ }
    companion object {
        const val KEY = "d10.kwsSilenceGate"
        fun eligible(device: String, suppressed: Boolean, playback: Boolean, standby: Boolean) =
            device == "d10" && standby && !suppressed && !playback
    }
}

/** 16 kHz mono, 20 ms per frame. Only the keyword stream is gated, never speech capture.
 * Negative result: skip this frame. Otherwise replay this many immediately preceding
 * skipped frames from WakeBuffer before feeding the current frame exactly once. */
internal class KwsSilenceGate {
    private var floor = 12f
    private var quiet = 0
    private var pending = 0
    fun reset() {
        quiet = 0
        pending = 0
        floor = 12f
    }

    fun step(frame: ShortArray): Int {
        // AC RMS ignores mic DC bias. Follow decreases quickly and rises slowly
        // so a spoken phrase cannot immediately train itself into the noise floor.
        var sum = 0
        var squares = 0L
        for (sample in frame) {
            val x = sample.toInt()
            sum += x
            squares += x*x
        }
        val n = frame.size
        val rms = sqrt((squares*n - sum.toLong()*sum).toFloat()) / n
        val threshold = (floor*1.65f + 4f).coerceIn(14f, 160f)
        floor += (rms.coerceAtMost(100f) - floor) * (if (rms < floor) .12f else .012f)
        if (rms >= threshold) quiet = 0
        else if (quiet < 75) quiet++
        else {
            pending = minOf(30, pending + 1)
            return -1
        }
        val replay = pending
        pending = 0
        return replay
    }
}
