package net.appsvc.bud.playback

class Snapshot {
    private var saved: Long? = null
    fun pending(version: Long) = saved == version
    fun remember(version: Long, playing: Boolean) { if (playing) saved = version }
    fun restore(version: Long): Boolean {
        val ok = version == saved
        saved = null
        return ok
    }
    fun discard() { saved = null }
}
