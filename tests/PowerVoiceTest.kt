import net.appsvc.bud.ui.QuietInput
import net.appsvc.bud.playback.Clock
import net.appsvc.bud.playback.VolumeScale
import net.appsvc.bud.voice.ConversationPolicy
import net.appsvc.bud.voice.SpeechEnvelope
import net.appsvc.bud.voice.WakeBuffer
import net.appsvc.bud.voice.WakeModel

import net.appsvc.bud.voice.KwsTrial
import net.appsvc.bud.voice.KwsSilenceGate
import net.appsvc.bud.voice.ActiveTime
import net.appsvc.bud.voice.PlayStart
import net.appsvc.bud.voice.splitHours
import java.util.TimeZone
import java.util.Calendar

private fun testStandby() {
    check(KwsTrial.eligible("d10",false,false,true))
    check(!KwsTrial.eligible("generic",false,false,true))
    check(!KwsTrial.eligible("d10",true,false,true))
    check(!KwsTrial.eligible("d10",false,true,true))
    check(!KwsTrial.eligible("d10",false,false,false))
    val gate=KwsSilenceGate()
    val quiet=ShortArray(320){900} // DC bias, no voice
    val sound=ShortArray(320){if(it%2==0) 48 else -48}
    val stats=KwsTrial(true)
    fun frame(pcm:ShortArray)=gate.step(pcm).also { stats.count(it) }
    repeat(75){check(frame(quiet)==0)}
    repeat(90){check(frame(quiet)==-1)}
    check(frame(sound)==30 && stats.skipped==60L && stats.frames==166L)
    repeat(75){check(frame(quiet)==0)}
    repeat(4){check(frame(quiet)==-1)}
    check(frame(sound)==4 && stats.skipped==60L)
    repeat(100){frame(quiet)}
    gate.reset()
    check(frame(sound)==0)
    val full=ShortArray(320){if(it%2==0) Short.MAX_VALUE else Short.MIN_VALUE}
    repeat(200){ check(frame(full)==0) }
    val ring=WakeBuffer()
    repeat(44){n->ring.append(ShortArray(320){n.toShort()})}
    val frame = ShortArray(320)
    for (back in 30 downTo 1) {
        check(ring.copyFrame(back,frame) && frame.all { it.toInt()==44-back })
    }
    check(!ring.copyFrame(31,frame) && !ring.copyFrame(0,frame))
    ring.keyword()
    check(ring.take().size==3200 && !ring.copyFrame(1,frame))
    check(WakeModel.from(null)==WakeModel.SHERPA)
    check(WakeModel.from("invalid")==WakeModel.SHERPA)
    check(WakeModel.from("yaya-c")==WakeModel.YAYA_E45)
    check(WakeModel.SHERPA.asset == null && WakeModel.SHERPA.threshold == null)
    check(WakeModel.entries.size == 2)
    val e45 = WakeModel.from("yaya-e45")
    check(e45 == WakeModel.YAYA_E45 && e45.asset == "kws/yaya-e45.bin" && e45.threshold == .997f)
    println("PASS D10 standby gate, DC, hold, pre-roll, bypass and net frames")
}

private fun testActivity() {
    val clock = ActiveTime()
    var total = 0L
    fun step(t:Long,on:Boolean,save:Boolean=false) = clock.update(t,t,on,save) { _,ms -> total+=ms }
    check(step(0,false)==0L)
    clock.browse(1000)
    check(step(1000,false)==30000L)
    step(5000,true)
    step(9000,true,true)
    step(15000,true)
    step(35000,false)
    check(total==34000L)
    clock.browse(40000)
    step(40000,false)
    step(90000,false,true)
    check(total==64000L)
    step(100000,true)
    step(120000,false)
    step(130000,true)
    step(140000,false)
    check(total==94000L)
    val token=PlayStart()
    check(token.firstStart() && !token.firstStart() && PlayStart().firstStart())
    val zone=TimeZone.getTimeZone("Asia/Shanghai")
    val date=Calendar.getInstance(zone).apply {clear();set(2026,11,28,23,59,50)}
    val parts=mutableListOf<Triple<Int,Int,Long>>()
    splitHours(date.timeInMillis,25000L,zone) { at,hour,ms ->
        date.timeInMillis=at
        parts+=Triple(date.get(Calendar.DAY_OF_MONTH),hour,ms)
    }
    check(parts==listOf(Triple(28,23,10000L),Triple(29,0,15000L)))
    println("PASS active time union, pause/resume, replay, expiry and local midnight")
}

fun main(){
    testStandby()
    testActivity()
    val input = QuietInput(8f,55f)
    fun tap(x:Float,time:Long):Boolean {
        input.start(x,5f,time)
        return input.finish(x,5f,time+50)
    }
    check(!tap(6f,100) && tap(8f,300))
    check(!tap(5f,400) && !tap(5f,950))
    check(!tap(100f,1150))
    input.start(100f,5f,1320)
    input.move(140f,5f)
    check(!input.finish(100f,5f,1380))
    check(!tap(100f,1510))
    input.cancelTouch()
    check(!tap(100f,1700))
    check(!input.press(82,1900))
    check(!input.press(82,1990))
    input.release(82)
    check(input.press(82,2170))
    input.release(82)
    check(!input.press(79,2400))
    input.release(79)
    check(!input.press(82,2600))
    input.release(82)
    check(!input.press(82,3050))
    input.reset()
    check(!input.press(82,3100))
    println("PASS quiet screen taps, drag rejection, key timing, release and reset")
    val clock=Clock(0)
    clock.timer(0,30)
    clock.touch(900000)
    clock.configure(1700000,5,true)
    clock.validSpeech(1799500)
    clock.speaking(1799700)
    check(clock.remaining(1799900)==1 && clock.expired(1800000))
    check(clock.gain(1798500)==.5f)
    clock.timer(1800000,0)
    check(!clock.expired(5400000))
    clock.configure(5400000,5,false)
    check(clock.deadline==5700000L)
    clock.speaking(5699000)
    check(clock.deadline==5725000L)
    clock.speaking(5720000)
    check(clock.deadline==5725000L)
    clock.finishSpeech()
    check(clock.expired(5700000))
    val valid=Clock(0,1)
    valid.speaking(59900)
    valid.validSpeech(62000)
    check(valid.deadline==122000L)
    for(config in listOf(0,5,8,10)){
        check(ConversationPolicy.waitSeconds(config,"")==config)
        check(ConversationPolicy.waitSeconds(config,"play_match")==minOf(config,5))
        check(ConversationPolicy.waitSeconds(config,"volume")==minOf(config,4))
        check(ConversationPolicy.waitSeconds(config,"pause")==minOf(config,4))
    }
    check(!ConversationPolicy.expired(4999L,5000L,false))
    check(ConversationPolicy.expired(5000L,5000L,false))
    check(ConversationPolicy.expired(5400L,5000L,false))
    check(!ConversationPolicy.expired(5200L,5000L,true))
    check(VolumeScale.limit(7,8,7)==7)
    check(VolumeScale.limit(12,13,7)==12)
    check(VolumeScale.limit(12,11,7)==11)
    check(VolumeScale.limit(0,-1,7)==0)
    for(max in listOf(1,7,15,25,100,150)){
        for(cap in 0..100)for(value in 0..100){
            val index=VolumeScale.index(value,max,cap)
            check(index in 0..max*cap/100)
            check(VolumeScale.percent(index,max)<=cap)
        }
    }
    check(!ConversationPolicy.hasSpeechBody(FloatArray(16000)))
    check(!ConversationPolicy.hasSpeechBody(FloatArray(16000){.07f}))
    check(!ConversationPolicy.hasSpeechBody(FloatArray(16000){if(it==1200) .8f else 0f}))
    fun voiced(n:Int) = FloatArray(16000){if(it>=320*n) 0f else if(it%50<25) .03f else -.03f}
    check(!ConversationPolicy.hasSpeechBody(voiced(7)))
    check(ConversationPolicy.hasSpeechBody(voiced(8)))
    for ((mode,ms) in listOf(Triple(false,false,false) to 160, Triple(false,true,false) to 240,
        Triple(true,false,false) to 240, Triple(false,false,true) to 400)) {
        val limit=ConversationPolicy.minSpeechMs(mode.first,mode.second,mode.third)
        check(limit==ms)
        check(!ConversationPolicy.hasSpeechBody(voiced(ms/20-1),limit))
        check(ConversationPolicy.hasSpeechBody(voiced(ms/20),limit))
    }
    val ring=WakeBuffer()
    repeat(40){k->ring.append(ShortArray(320){k.toShort()})}
    ring.keyword()
    repeat(8){k->ring.append(ShortArray(320){(40+k).toShort()})}
    val tail=ring.take()
    check(tail.size==18*320 && tail.first()==30.toShort() && tail.last()==47.toShort())
    check(ring.take().isEmpty())
    val level=SpeechEnvelope()
    level.append(ByteArray(2400){if(it%2==0)0 else -32},0,2400)
    level.append(ByteArray(2400),0,2400)
    check(level.at(0)==1f && level.at(1200)==0f)
    repeat(32){level.append(ByteArray(2400),0,2400)}
    check(level.at(0)==0f)
    println("PASS timer, charging, expiry, speech grace, follow-ups, volume clamps, wake buffer and PCM levels")
}
