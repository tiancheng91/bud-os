import net.appsvc.bud.voice.VadSegment

fun main() {
    var sample = 0
    var p = 0f
    val gate = VadSegment(.5f) { hop ->
        check(hop.size == 256)
        for (s in hop) check(s == (sample++).toShort())
        p
    }
    var sent = 0
    fun frame() = gate.accept(ShortArray(320) { (sent++).toShort() })
    repeat(800) { check(frame() == null) }
    check(sample == sent && gate.start == -1)
    p = .9f
    repeat(8) { check(frame() == null && gate.start == -1) }
    check(frame() == null && gate.start == 256000 - 256)
    p = .4f
    repeat(40) { check(frame() == null) }
    p = 0f
    repeat(32) { check(frame() == null) }
    val result = checkNotNull(frame())
    check(result.size == (11 + 50 + 1 + 1) * 256)
    result.forEachIndexed { i, s -> check(s == (gate.start + i).toShort() / 32768f) }
    gate.reset()
    check(gate.start == -1)
    sent = 0
    sample = 0
    repeat(200) {
        p = if (it % 2 == 0) 1f else 0f
        check(frame() == null && gate.start == -1)
    }
}
