package net.appsvc.bud

internal fun lowUnplugged(level: Int, scale: Int, plugged: Int): Boolean =
    plugged == 0 && scale > 0 && level in 0..(scale / 10)

internal fun criticalBattery(level: Int, scale: Int, plugged: Int, guarded: Boolean): Boolean =
    when {
        plugged > 0 -> false
        plugged < 0 || scale <= 0 || level !in 0..scale -> guarded
        else -> level.toLong() * 100 <= scale.toLong() * (if (guarded) 7 else 5)
    }

internal fun parkRecorder(buttonOnly: Boolean, manualStart: Boolean, standby: Boolean,
                          media: Boolean): Boolean =
    buttonOnly && !manualStart && (standby || media)

// Each press commits exactly one gesture. All time values use uptimeMillis.
internal class D10Keys {
    enum class Key { ORANGE, A, BACK }
    enum class Gesture { SINGLE, DOUBLE, HOLD }
    var key: Key? = null
        private set
    private var pressed = false
    private var second = false
    private var held = false
    var deadline = 0L
        private set
    fun reset() {
        key = null
        pressed = false
        second = false
        held = false
        deadline = 0
    }
    fun down(k: Key, at: Long) {
        if (pressed && k == key) return
        second = k == key && !pressed && at < deadline
        key = k
        pressed = true
        held = false
        deadline = at + if (k == Key.ORANGE) 600L else 1200L
    }
    fun expire(at: Long): Gesture? {
        if (key == null || held || at < deadline) return null
        if (!pressed) {
            reset()
            return Gesture.SINGLE
        }
        held = true
        return Gesture.HOLD
    }
    fun up(k: Key, at: Long): Gesture? {
        if (key != k || !pressed) return null
        val result = when {
            held -> null
            at >= deadline -> Gesture.HOLD
            second -> Gesture.DOUBLE
            else -> {
                pressed = false
                deadline = at + 300L
                return null
            }
        }
        reset()
        return result
    }
}

internal object DarkPlayback {
    fun target(page: String, manual: Boolean, voice: Boolean) =
        if (manual && !voice && page == "quiet") "dark" else page

    fun transport(key: D10Keys.Key, action: D10Keys.Gesture) = when (key) {
        D10Keys.Key.ORANGE -> action != D10Keys.Gesture.HOLD
        D10Keys.Key.A -> action == D10Keys.Gesture.DOUBLE
        D10Keys.Key.BACK -> false
    }

    fun hold(enabled: Boolean, playing: Boolean, saving: Boolean, locking: Boolean) =
        enabled && playing && !saving && !locking
}
