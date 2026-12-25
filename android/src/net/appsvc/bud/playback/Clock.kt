package net.appsvc.bud.playback

// Milliseconds from elapsedRealtime, never wall time. Display timeout belongs to Android.
class Clock(now: Long, minutes: Int = 15) {
    private val idleMs = minutes.coerceIn(1,120) * 60_000L
    var display = now + 30_000L
        private set
    var deadline = now + idleMs
        private set
    fun touch(now: Long) { display = now + 30_000L; validSpeech(now) }
    fun validSpeech(now: Long) { if (!expired(now)) deadline = now + idleMs }
    fun expired(now: Long) = now >= deadline
    // One deadline when idle. Schedule writes only during playback and fade only in the last 3 s.
    fun nextDelay(now:Long,audible:Boolean,saveAt:Long?):Long {
        val left=deadline-now
        if(left<=0)return 0
        if(!audible)return left
        val fade=if(left<=3000) minOf(left,200L) else left-3000
        return if(saveAt==null)fade else minOf(fade,(saveAt-now).coerceAtLeast(1))
    }
    fun gain(now: Long) = ((deadline - now) / 3000f).coerceIn(0f, 1f)
}
