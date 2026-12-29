package net.appsvc.bud.voice

/** Preserve the 16 kHz stream across recorder (320) and TEN (256) boundaries. */
internal class VadSegment(private val threshold: Float, private val score: (ShortArray) -> Float) {
    private val hop = ShortArray(256)
    // 15 s question + 640 ms endpoint silence. Allocate only on first question.
    private val ring by lazy { ShortArray(16 * 16000) }
    private var used = 0
    private var position = 0
    private var high = -1
    private var low = -1
    var start = -1
        private set

    fun reset() {
        if (position > 0) ring.fill(0, 0, minOf(position, ring.size))
        hop.fill(0)
        used = 0
        position = 0
        high = -1
        low = -1
        start = -1
    }

    fun accept(pcm: ShortArray): FloatArray? {
        var offset = 0
        while (offset < pcm.size) {
            val n = minOf(hop.size - used, pcm.size - offset)
            pcm.copyInto(hop, used, offset, offset + n)
            used += n
            offset += n
            if (used < hop.size) break
            used = 0
            hop.copyInto(ring, position % ring.size)
            position += hop.size
            val p = score(hop)
            check(p in 0f..1f)
            if (p > threshold) {
                low = -1
                if (high < 0) high = position
                if (start < 0 && position - high >= 2560) {
                    start = maxOf(0, position - 2560 - 2 * hop.size)
                }
            } else if (start < 0) {
                high = -1
            } else if (p <= threshold - .15f) {
                if (low < 0) low = position
                if (position - low >= 10240) {
                    val count = position - 10240 - start
                    if (count !in 2560..240000) return FloatArray(0)
                    val data = ring
                    return FloatArray(count) { data[(start + it) % data.size] / 32768f }
                }
            }
        }
        return null
    }
}
