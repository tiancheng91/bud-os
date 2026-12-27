import net.appsvc.bud.playback.Clock
import net.appsvc.bud.playback.VolumeScale
import net.appsvc.bud.voice.ConversationPolicy
import net.appsvc.bud.voice.SpeechEnvelope
import net.appsvc.bud.voice.WakeBuffer

fun main(){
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
