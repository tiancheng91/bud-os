package net.appsvc.bud.ui.child

import kotlin.random.Random

/** Time-based motion. A still pose has no frame clock. All times are uptime in ms. */
internal class BudMotion(private val random: Random = Random.Default) {
    enum class Mood { IDLE, MUSIC, LISTEN, THINK, TALK, DROWSY, SLEEP }
    private enum class Action(val duration: Int) {
        BLINK(210), TILT(1560), LEAF(960), SWAY(1840), TAP(520)
    }

    var mood = Mood.IDLE
        private set
    var tilt = 0f
        private set
    var lift = 0f
        private set
    var leaf = 0f
        private set
    var closed = 0f
        private set
    var mouth = 1f
        private set
    var eyes = 1f
        private set

    var tuck = 0f
        private set
    var breath = 0f
        private set
    var yawn = 0f
        private set

    private var action: Action? = null
    private var started = 0L
    private var fromTilt = 0f
    private var fromLift = 0f
    private var fromClosed = 0f
    private var fromMouth = 1f
    private var fromLeaf = 0f
    private var fromEyes = 1f
    private var transition = 0
    private var blinkAt = 0L
    private var moveAt = 0L
    private var direction = 1f

    private fun nextBlink(now: Long) = now + random.nextLong(6500, 12001)

    fun enter(next: Mood, now: Long, animate: Boolean) {
        fromTilt = tilt
        fromLift = lift
        fromClosed = closed
        fromMouth = mouth
        fromLeaf = leaf
        fromEyes = eyes
        mood = next
        tuck = 0f
        breath = 0f
        yawn = 0f
        action = null
        started = now
        transition = when {
            !animate -> 0
            next == Mood.SLEEP -> 2200
            next == Mood.DROWSY -> 1050
            next == Mood.LISTEN -> 430
            next == Mood.THINK -> 880
            else -> 280
        }
        blinkAt = nextBlink(now)
        moveAt = now + random.nextLong(16500, 27001)
    }

    fun songChanged(now: Long) {
        if(mood!=Mood.MUSIC)return
        enter(mood, now, true)
        direction=if(random.nextBoolean())1f else -1f
        action=Action.SWAY
    }

    fun tap(now: Long) {
        if ((mood != Mood.IDLE && mood != Mood.MUSIC) || action == Action.TAP) return
        enter(mood, now, true)
        action = Action.TAP
    }

    private fun ease(x: Float): Float {
        val p = x.coerceIn(0f, 1f)
        return p * p * (3f - 2f * p)
    }
    private fun pulse(t: Float, rise: Float, fall: Float) =
        ease(t / rise) * ease((1f - t) / fall)
    private fun mix(a: Float, b: Float, t: Float) = a + (b - a) * t

    /** Delay until the next useful redraw. -1 means wait for an explicit state change. */
    fun step(now: Long, level: Float = 0f, animate: Boolean = true): Long {
        val casual = animate && (mood == Mood.IDLE || mood == Mood.MUSIC)
        if (casual && action == null && now >= minOf(blinkAt, moveAt)) {
            started = now
            direction = if (random.nextBoolean()) 1f else -1f
            action = when {
                now < moveAt -> Action.BLINK
                mood == Mood.MUSIC -> Action.SWAY
                random.nextBoolean() -> Action.TILT
                else -> Action.LEAF
            }
        }
        val elapsed = (now - started).coerceAtLeast(0)
        if (mood == Mood.SLEEP) {
            // Close the eyes first, let the blanket follow the nod, then settle.
            val t = if (animate && transition > 0) elapsed.toFloat() else 10200f
            val nod = ease((t - 620f) / 1580f)
            closed = ease((t - 280f) / 950f)
            yawn = pulse(t / 1500f, .44f, .5f)
            mouth = 0f
            tuck = ease((t - 980f) / 1220f)
            val cycle = ((t - 2200f).coerceAtLeast(0f) % 4000f) / 4000f
            breath = if (t < 10200f) pulse(cycle, .42f, .58f) else 0f
            tilt = -8f * nod + 2f * yawn
            lift = 13f * nod - 5f * yawn - 2.6f * breath
            leaf = -13f * ease((t - 850f) / 1350f) + 5f * yawn + 2f * breath
            return when {
                t < 2200f -> 50L
                t < 10200f -> 125L
                else -> -1L
            }
        }
        val moving = animate && elapsed < transition
        val f = if (moving) ease(elapsed.toFloat() / transition) else 1f
        val listening = mood == Mood.LISTEN
        val sleepy = mood == Mood.DROWSY
        val thinking = mood == Mood.THINK
        val oldMouth = mouth
        tilt = mix(fromTilt, when { listening -> 12f; sleepy -> -5f; thinking -> -3f; else -> 0f }, f)
        lift = mix(fromLift, when { listening -> -3f; sleepy -> 6f; else -> 0f }, f)
        closed = mix(fromClosed, if (sleepy) 1f else 0f, f)
        eyes = mix(fromEyes, if (listening) 1.12f else 1f, f)
        leaf = mix(fromLeaf, if (sleepy) -7f else 0f, f)
        mouth = mix(fromMouth, when { sleepy -> 0f; listening || thinking -> .24f; else -> 1f }, f)
        if (listening && moving) {
            lift -= 2f * pulse(f, .42f, .58f)
            leaf -= 6f * pulse(f, .6f, .4f)
        }
        if (thinking && moving) leaf += flutter(f)
        if (mood == Mood.TALK) {
            mouth = if (animate) mix(oldMouth, .11f + .89f * level.coerceIn(0f, 1f), .60f) else .64f
        }
        val current = action
        if (casual && current != null) {
            val p = (elapsed.toFloat() / current.duration).coerceAtMost(1f)
            when (current) {
                Action.BLINK -> closed = pulse(p, .38f, .49f)
                Action.TAP -> {
                    lift -= 8f * pulse(p, .34f, .66f)
                    closed = maxOf(closed, pulse(p, .22f, .53f))
                    leaf += 7f * pulse(p, .55f, .45f)
                }
                Action.TILT -> {
                    tilt = direction * 6f * pulse(p, .34f, .44f)
                    leaf = -direction * 4f * pulse(p - .06f, .35f, .48f)
                }
                Action.LEAF -> leaf = direction * flutter(p)
                Action.SWAY -> {
                    closed = pulse(p, .16f, .21f)
                    tilt = direction * 5f * (pulse(2*p, .5f, .5f) - pulse(2*p-1, .5f, .5f))
                    lift = 2f * closed
                    leaf = -tilt * .65f
                }
            }
            if (p >= 1f) {
                action = null
                blinkAt = nextBlink(now)
                if (current != Action.BLINK) moveAt = now + random.nextLong(20000, 37001)
                else moveAt = maxOf(moveAt, now + 3200)
            }
        }
        if (!moving) transition = 0
        return when {
            !animate -> -1L
            moving || action != null -> 40L
            mood == Mood.TALK -> 66L
            casual -> minOf(blinkAt, moveAt) - now
            else -> -1L
        }
    }

    private fun flutter(p: Float) = 8f * pulse(p*2, .5f, .5f) - 3f * pulse(p*2-1, .5f, .5f)
}
