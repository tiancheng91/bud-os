import net.appsvc.bud.voice.Usage
import net.appsvc.bud.catalog.natural
import net.appsvc.bud.playback.Clock
import net.appsvc.bud.playback.Snapshot
import net.appsvc.bud.ui.Viewport
import net.appsvc.bud.voice.ChildAge
import java.util.GregorianCalendar

fun main() {
    check(Usage(seconds=3600, characters=10000).estimate()=="¥1.8900")
    check(Usage(uncached=1000000,cached=1000000,output=1000000).estimate()=="¥5.0200 ～ ¥10.0400")
    check(Usage(missing=1).estimate()=="暂无估价")
    check(Usage(audioMs=1200).audioLabel=="1.2 秒" && Usage(audioMs=1001).audioLabel=="1.001 秒")
    check(Usage(seconds=7, priorSeconds=7).audioLabel=="旧版未记录")
    check(Usage(seconds=9, priorSeconds=7, audioMs=1200).audioLabel=="1.2 秒（升级后）")
    println("PASS daily usage cost and missing receipts")
    val today = GregorianCalendar(2025,1,28,12,0)
    check(ChildAge.months(null,today)==null)
    check(ChildAge.months("2024-02-29",today)==12)
    check(ChildAge.months("2024-01-31",today)==13)
    check(ChildAge.months("2025-03-01",today)==null)
    check(ChildAge.months("2025-02-29",today)==null)
    check(ChildAge.months("2025-02-28",today)==0)
    check(ChildAge.months("2023-03-02",today)==23)
    check(ChildAge.band(null)=="")
    check(listOf(11,12,24,36,60).map{ChildAge.band(it)}==listOf("baby","words","phrases","curious","older"))
    println("PASS birthday calendar boundaries, coarse bands")

    val landscape=Viewport(1280,720,1f)
    check(landscape.wide && landscape.heroWidth in 540..650 && landscape.heroHeight==720)
    for (view in listOf(Viewport(480,270,1f),Viewport(800,480,1.5f),Viewport(1280,720,2f))) {
        check(view.splitContent && view.railWidth>=view.dp(148))
        check(view.width-view.railWidth-3*view.margin>=view.dp(250))
    }
    check(!Viewport(480,800,1.5f).splitContent && !Viewport(320,240,1f).splitContent)
    val small=Viewport(240,320,.75f)
    check(!small.wide && small.compact && !small.showShortcuts && small.heroWidth==240)
    for ((w,h) in listOf(240 to 320,320 to 240,360 to 740,600 to 600,720 to 1280,1080 to 2340,1920 to 1080)) {
        for(density in listOf(.75f,1f,2f,3f)) {
            val view=Viewport(w,h,density)
            check(view.heroWidth<=w && view.heroHeight<=h)
            check(view.header>=view.touch && view.heroHeight>view.header)
            check(if(view.wide)w-view.heroWidth>=view.touch*3 else h-view.heroHeight>=view.touch*3)
        }
    }
    val custom=Clock(1000,30)
    check(custom.display==31000L && custom.deadline==1801000L)
    custom.validSpeech(720000)
    check(custom.deadline==2520000L && custom.display==31000L)
    check(Clock(0,1).expired(60000) && !Clock(0,120).expired(7199999))
    val c=Clock(0)
    check(c.nextDelay(0,false,null)==900000L)
    check(c.nextDelay(0,true,30000L)==30000L)
    check(c.nextDelay(890000L,true,920000L)==7000L)
    check(c.nextDelay(899950L,true,null)==50L)
    check(c.nextDelay(900000L,true,null)==0L)
    check(29000<c.display&&c.display==30000L)
    check(!c.expired(899000)&&c.expired(900000))
    check(c.gain(898500)==.5f)
    c.validSpeech(720000)
    check(c.display==30000L&&c.deadline==1620000L)
    c.validSpeech(1620000)
    check(c.expired(1620000))
    val s=Snapshot()
    s.remember(1,true);check(s.restore(1));check(!s.restore(1))
    s.remember(1,true);check(!s.restore(2))
    s.remember(3,true);s.discard();check(!s.restore(3))
    check(listOf("第10集","第2集","第1集").sortedBy(::natural)==listOf("第1集","第2集","第10集"))
    println("PASS default and custom clock, energy scheduling, fade, expiry, resume, invalidation, natural sort")
}
