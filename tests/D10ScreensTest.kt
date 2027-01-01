import net.appsvc.bud.DarkPlayback
import net.appsvc.bud.D10Keys
import net.appsvc.bud.D10Keys.Key
import net.appsvc.bud.D10Keys.Gesture
import net.appsvc.bud.Talk
import net.appsvc.bud.Screens
import net.appsvc.bud.sleepMinutes
import net.appsvc.bud.playback.Clock

import net.appsvc.bud.lowUnplugged
import net.appsvc.bud.criticalBattery
import net.appsvc.bud.parkRecorder

fun main() {
    val direct = net.appsvc.bud.QuietTimer()
    check(direct.screen(DarkPlayback.target("quiet", true, false), false, 42L) == "dark")
    check(direct.deadline == 0L)
    check(DarkPlayback.target("quiet", false, false) == "quiet")
    check(DarkPlayback.target("quiet", true, true) == "quiet")
    for (mode in listOf("rest", "sleep", "dark", "PLAYER"))
        check(DarkPlayback.target(mode, true, false) == mode)
    for (mask in 0 until 16)
        check(DarkPlayback.hold(mask and 1 != 0, mask and 2 != 0,
            mask and 4 != 0, mask and 8 != 0) == (mask == 3))
    for (key in Key.values()) for (action in Gesture.values())
        check(DarkPlayback.transport(key, action) == (key to action in setOf(
            Key.ORANGE to Gesture.SINGLE, Key.ORANGE to Gesture.DOUBLE, Key.A to Gesture.DOUBLE)))
    println("PASS D10 manual dark, transport keys and power policy")
    for (key in Key.values()) {
        val keys = D10Keys()
        val hold = if (key == Key.ORANGE) 600L else 1200L
        keys.down(key, 0)
        check(keys.up(key, 50) == null && keys.expire(349) == null)
        check(keys.expire(350) == Gesture.SINGLE && keys.expire(500) == null)
        keys.down(key, 0)
        keys.up(key, 50)
        keys.down(key, 340)
        check(keys.up(key, 400) == Gesture.DOUBLE && keys.expire(900) == null)
        keys.down(key, 0)
        keys.down(key, 300)
        check(keys.expire(hold-1) == null && keys.expire(hold) == Gesture.HOLD)
        check(keys.up(key, hold+1) == null && keys.expire(3000) == null)
        keys.down(key, 0)
        check(keys.up(key, hold+1) == Gesture.HOLD)
        keys.down(key, 0)
        keys.reset()
        check(keys.up(key, 20) == null && keys.expire(3000) == null)
    }
    check(criticalBattery(5,100,0,false))
    check(!criticalBattery(6,100,0,false))
    check(criticalBattery(7,100,0,true))
    check(!criticalBattery(8,100,0,true))
    check(!criticalBattery(0,100,1,true))
    check(!criticalBattery(-1,100,0,false))
    check(criticalBattery(1,20,0,false))
    check(parkRecorder(true,false,true,false))
    check(parkRecorder(true,false,false,true))
    check(!parkRecorder(false,false,true,false))
    check(!parkRecorder(true,true,false,true))
    check(!parkRecorder(true,true,true,false))
    check(!parkRecorder(true,false,false,false))
    println("PASS D10 battery guard, charging recovery, button recording")
    check(lowUnplugged(10,100,0) && lowUnplugged(0,100,0))
    check(!lowUnplugged(11,100,0) && !lowUnplugged(5,100,1))
    check(!lowUnplugged(-1,100,0) && !lowUnplugged(0,0,0))
    check(sleepMinutes(null,false,true) == 2)
    check(sleepMinutes(null,true,true) == 15)
    check(sleepMinutes(1,false,true) == 1 && sleepMinutes(30,false,true) == 30)
    check(sleepMinutes(null,false) == 5 && sleepMinutes(null,true) == 15)
    for (minutes in listOf(1,5,10,15,30,120)) {
        for (playing in listOf(false,true)) check(sleepMinutes(minutes,playing) == minutes)
    }
    val clock = Clock(0L, sleepMinutes(null,false))
    check(clock.deadline == 300_000L)
    clock.configure(20_000L, sleepMinutes(null,true), false)
    clock.configure(400_000L, sleepMinutes(null,true), false)
    check(clock.deadline == 920_000L)
    clock.configure(410_000L, sleepMinutes(null,false), false)
    check(clock.deadline == 710_000L)
    clock.timer(415_000L, 30)
    clock.configure(500_000L, sleepMinutes(null,true), false)
    check(clock.deadline == 2_215_000L)
    println("PASS D10 automatic sleep and timer priority")
    for (page in listOf("HOME","PLAYER","LIBRARY","LEARNING","lesson","story","narration")) {
        check(Screens.inline(true,false,page))
        check(!Screens.inline(false,false,page) && !Screens.inline(true,true,page))
    }
    for (page in listOf("quiet","dark","rest","parents","sleep","chat"))
        check(!Screens.inline(true,false,page))
    for (enabled in listOf(false,true)) {
        check(Screens.talk(false,true,enabled)==Talk.CHAT)
        check(Screens.talk(true,true,enabled)==Talk.HOME)
        check(Screens.talk(false,false,enabled)==if(enabled) Talk.QUIET else Talk.HOME)
    }
    val timer = net.appsvc.bud.QuietTimer()
    check(timer.screen("quiet", false, 0L) == "quiet")
    check(timer.deadline == 10_000L)
    check(timer.screen("quiet", false, 9999L) == "quiet")
    check(timer.screen("quiet", false, 10_000L) == "dark")
    check(timer.screen("quiet", false, 85_000L) == "dark")
    check(timer.screen("quiet", true, 86_000L) == "quiet")
    check(timer.deadline == 0L)
    check(timer.screen("quiet", true, 120_000L) == "quiet")
    check(timer.screen("quiet", false, 121_000L) == "quiet")
    check(timer.screen("quiet", true, 130_999L) == "quiet")
    check(timer.screen("quiet", true, 131_000L) == "quiet")
    check(timer.screen("quiet", false, 135_000L) == "quiet")
    check(timer.screen("quiet", false, 145_000L) == "dark")
    for (other in listOf("HOME", "PLAYER", "rest", "sleep", "dark")) {
        check(timer.screen(other, false, 150_000L) == other && timer.deadline == 0L)
        check(timer.screen("quiet", false, 151_000L) == "quiet")
    }
    timer.reset()
    check(timer.deadline == 0L)
    println("PASS Quiet timeout, active voice, replay, exit and restart")
    for (page in listOf("HOME", "PLAYER", "LIBRARY", "LEARNING")) {
        for (mask in 0 until 512) {
            fun on(bit: Int) = (mask and (1 shl bit)) != 0
            val result = Screens.resolve(page, on(0), on(1), on(2), on(3), on(4), on(5), on(6), on(7), on(8))
            check((result == "quiet") == (!on(0) && !on(1) && on(2) && on(3)))
            check((result == "dark") == (!on(0) && !on(1) && on(2) && !on(3)))
            if (on(0)) check(result == "rest")
            else if (on(1)) check(result == "sleep")
            else if (!on(2)) {
                when {
                    on(4) -> check(result == "story")
                    on(5) -> check(result == "lesson")
                    on(6) -> check(result == "narration")
                    !on(7) -> check(result == page)
                    on(8) -> check(result == page)
                    else -> check(result == "chat")
                }
            }
        }
    }
    println("PASS shared screen priority: 2048 combinations")
}
