package net.appsvc.bud.voice

/** FunASR 119 interpolated checkpoint. One detector per recorder thread. */
internal class NativeWake {
    private external fun create(): Long
    private external fun release(handle: Long)
    private external fun score(handle: Long, pcm: ShortArray): Float
    private var handle = 0L
    init {
        System.loadLibrary("ten_vad")
        System.loadLibrary("budwake")
        reset()
    }

    // Native scores already include four-frame smoothing.
    fun accept(frame: ShortArray) = score(handle, frame) >= 0.5609829425811768f

    fun reset() {
        close()
        handle = create()
        check(handle != 0L)
    }

    fun close() {
        if (handle != 0L) release(handle)
        handle = 0L
    }
}
