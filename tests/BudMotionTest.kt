import net.appsvc.bud.ui.child.BudMotion
import net.appsvc.bud.ui.child.BudMotion.Mood
import kotlin.random.Random

fun main() {
    var maxFrames = 0
    for (mood in listOf(Mood.IDLE, Mood.MUSIC)) {
        repeat(100) { seed ->
            val m = BudMotion(Random(seed))
            m.enter(mood, 0, false)
            var time = 0L
            var frames = 0
            var sawGesture = false
            var sawBlink = false
            while (time < 60000) {
                val delay = m.step(time)
                if (time == 0L) check(delay in 6500..12000)
                check(delay > 0 && m.closed in 0f..1f && m.tilt in -6f..6f && m.leaf in -8f..8f)
                if (m.closed > .95f) sawBlink = true
                if (kotlin.math.abs(m.tilt) > 3 || kotlin.math.abs(m.leaf) > 4) sawGesture = true
                time += delay
                check(++frames <= 180)
            }
            check(sawGesture && sawBlink)
            maxFrames = maxOf(maxFrames, frames)
        }
    }
    val sway = BudMotion()
    sway.enter(Mood.MUSIC,0,false)
    sway.songChanged(10)
    check(sway.step(470)==40L && kotlin.math.abs(sway.tilt)>4f)
    sway.step(1850)
    check(sway.tilt==0f)
    val m = BudMotion()
    m.enter(Mood.IDLE, 0, false)
    m.tap(0)
    m.step(130)
    check(m.lift < -4 && m.closed > .8f)
    m.step(520)
    check(m.lift == 0f && m.closed == 0f)
    m.enter(Mood.LISTEN, 600, true)
    check(m.step(1100) == -1L && m.eyes > 1f && m.tilt > 0f)
    m.enter(Mood.THINK, 1200, true)
    check(m.step(1500) == 40L && m.leaf > 5f)
    check(m.step(2100) == -1L && m.leaf == 0f)
    m.enter(Mood.TALK, 2200, true)
    val quiet = m.step(2600, 0f)
    val first = m.mouth
    check(quiet == 66L && m.step(2666, 1f) == 66L && m.mouth > first)
    m.enter(Mood.DROWSY, 2700, true)
    check(m.step(3800) == -1L && m.closed == 1f && m.lift > 0)
    for (mode in Mood.entries) {
        m.enter(mode, 3900, false)
        check(m.step(3900, animate=false) == -1L)
    }
    println("PASS 200 simulated idle/music minutes, max callbacks/min=$maxFrames, tap, listen, think, talk, doze, reduced motion")
}
