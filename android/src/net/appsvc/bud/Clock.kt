package net.appsvc.bud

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

data class Song(
    val uri: String, val title: String, val category: Int,
    val album: String = "", val artist: String = "", val genre: String = "", val track: Int = 0,
    val groupName: String = "", val albumSource: String = "",
    val artistSource: String = "", val genreSource: String = "",
    val needsTagging: Boolean = true, val favorite: Boolean = false,
    val language: String = "", val contentType: String = "", val vocal: String = "",
    val tempo: String = "", val scene: String = "",
    val question:String = "", val customQuestion:Boolean = false
)
private val digits = Regex("[0-9]+")
fun natural(title: String) = digits.replace(title.lowercase()) { it.value.padStart(15, '0') }

class Snapshot {
    private var saved: Long? = null
    fun remember(version: Long, playing: Boolean) { if (playing) saved = version }
    fun restore(version: Long): Boolean {
        val ok = version == saved
        saved = null
        return ok
    }
    fun discard() { saved = null }
}
