import net.appsvc.bud.access.MediaAccess
import net.appsvc.bud.access.PlayWindow
import java.util.Calendar
import java.util.TimeZone

fun main() {
    val day = PlayWindow()
    val night = PlayWindow(1200, 420)
    for (t in 0 until 1440) {
        check(day.allows(t) == (t in 420 until 1200))
        check(day.allows(t) != night.allows(t))
        check(day.copy(enabled = false).allows(t))
    }
    check(runCatching { PlayWindow(420, 420) }.isFailure)
    check(runCatching { PlayWindow(1, 1440) }.isFailure)
    fun at(date: Int, hour: Int, minute: Int) = Calendar.getInstance(TimeZone.getTimeZone("Asia/Shanghai")).apply {
        clear()
        set(2026, 11, date, hour, minute)
    }
    check(day.next(at(27,6,59)) == at(27,7,0).timeInMillis)
    check(day.next(at(27,7,0)) == at(27,20,0).timeInMillis)
    check(day.next(at(27,20,0)) == at(28,7,0).timeInMillis)
    check(night.next(at(27,23,59)) == at(28,7,0).timeInMillis)
    for (mask in 0..31) {
        fun on(i: Int) = mask and (1 shl i) != 0
        val access = MediaAccess(on(0),on(1),on(2),on(3),on(4))
        for (i in 0..4) check(access.allows(i) == on(i))
        check(!access.allows(-1))
        check(access.local == (on(0) || on(1) || on(2)))
        check(access.shelf(2) == (on(2) || on(4)))
        check(access.storyTitle.isNotEmpty() == access.shelf(2))
        check(access.storyTitle != "云故事" || on(4))
        check(access.storyTitle != "本地故事" || on(2))
        check(access.shelf(0) == on(0) && access.shelf(1) == on(1))
        check(!access.shelf(3) && !access.shelf(4))
        check(access.childSkill("nursery") == (on(0) && on(3)))
        check(access.childSkill("storybook") == on(3))
    }
    println("PASS play hours, midnight and all 32 child media combinations")
}
