package net.appsvc.bud.voice

/** Confined to the recorder thread. Each capture starts with fresh neural state. */
internal class NativeVad(private val threshold: Float) {
    private external fun create(threshold: Float): Long
    private external fun score(handle: Long, pcm: ShortArray): Float
    private external fun release(handle: Long)
    private var handle = 0L
    private val segment = VadSegment(threshold) { score(handle, it) }

    init {
        System.loadLibrary("ten_vad")
        System.loadLibrary("budwake")
    }

    fun start() {
        check(handle == 0L)
        handle = create(threshold)
        check(handle != 0L)
    }

    fun reset() {
        if (handle != 0L) release(handle)
        handle = 0L
        segment.reset()
    }

    fun accept(pcm: ShortArray) = segment.accept(pcm)
    val detected get() = segment.start >= 0
    val startSample get() = segment.start
}
