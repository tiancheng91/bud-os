import net.appsvc.bud.ui.QuietInput
import net.appsvc.bud.playback.Clock
import net.appsvc.bud.playback.VolumeScale
import net.appsvc.bud.voice.ConversationPolicy
import net.appsvc.bud.voice.SpeechEnvelope
import net.appsvc.bud.voice.WakeBuffer

fun main(){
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
