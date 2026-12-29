import net.appsvc.bud.ui.child.BudMotion
import net.appsvc.bud.ui.child.BudMotion.Mood
import kotlin.random.Random

fun main() {
    val rests = mutableSetOf<Int>()
    repeat(100) { seed ->
        val home = BudMotion(Random(seed), livelyHome=true)
        home.enter(Mood.IDLE,0,false)
        var now=0L
        var frames=0
        while(now<60_000L){
            val delay=home.step(now)
            check(delay>0 && ++frames<500)
            if(now==0L) check(delay in 2800L..4300L)
            if(delay>40) rests.add(home.tilt.toInt())
            now+=delay
        }
        home.enter(Mood.IDLE,now,false)
        check(home.step(now,animate=false)==-1L)
    }
    check(rests.containsAll(listOf(-6,0,5)))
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
    val sleep = BudMotion()
    sleep.enter(Mood.SLEEP,0,true)
    check(sleep.step(0)==50L && sleep.closed==0f && sleep.tuck==0f)
    check(sleep.step(680)==50L && sleep.yawn>.95f && sleep.lift<0f)
    check(sleep.step(1540)==50L && sleep.closed==1f && sleep.tuck in 0.2f..0.7f)
    check(sleep.step(2200)==125L && sleep.tuck==1f && sleep.yawn==0f)
    val resting = sleep.lift
    check(sleep.step(3880)==125L && sleep.lift<resting && sleep.closed==1f)
    check(sleep.step(10200)==-1L && sleep.lift==resting && sleep.breath==0f)
    sleep.enter(Mood.SLEEP,11000,false)
    check(sleep.step(11000,animate=false)==-1L && sleep.tuck==1f && sleep.closed==1f)
    for (mode in Mood.entries) {
        m.enter(mode, 3900, false)
        check(m.step(3900, animate=false) == -1L)
    }
    println("PASS 200 simulated idle/music minutes, max callbacks/min=$maxFrames, tap, listen, think, talk, doze, reduced motion")
}
