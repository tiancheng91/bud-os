package net.appsvc.bud.ui

/** Two short taps near one another, or two distinct presses of the same talk key. */
internal class QuietInput(private val slop: Float, private val radius: Float) {
    companion object { const val WINDOW = 350L }
    private var key = -1
    private var keyTime = -1L
    private var released = false
    private var down = -1L
    private var x = 0f
    private var y = 0f
    private var lastUp = -1L
    private var lastX = 0f
    private var lastY = 0f

    fun reset() {
        key = -1
        keyTime = -1
        released = false
        cancelTouch()
    }
    fun press(code: Int, time: Long): Boolean {
        cancelTouch()
        val twice = key == code && released && time - keyTime in 45L..WINDOW
        key = if (twice) -1 else code
        keyTime = time
        released = false
        return twice
    }
    fun release(code: Int) { if (code == key) released = true }
    fun cancelTouch() { down = -1; lastUp = -1 }
    fun start(px: Float, py: Float, time: Long) {
        down = time
        x = px
        y = py
    }
    private fun near(dx: Float, dy: Float, limit: Float) = dx*dx + dy*dy <= limit*limit
    fun move(px: Float, py: Float) {
        if (!near(px-x,py-y,slop)) cancelTouch()
    }
    fun finish(px: Float, py: Float, time: Long): Boolean {
        move(px,py)
        if (down < 0 || time - down !in 0L..250L) {
            cancelTouch()
            return false
        }
        val twice = lastUp >= 0 && down-lastUp in 30L..WINDOW && near(x-lastX,y-lastY,radius)
        lastUp = if (twice) -1 else time
        lastX = x
        lastY = y
        down = -1
        return twice
    }
}
