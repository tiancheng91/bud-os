package net.appsvc.bud.voice

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Only used during an explicitly opened question or follow-up window. */
internal class SpeechGate(threshold:Float) {
    private val detector=NativeVad(threshold)
    private var frames=0
    private var waitFrames=0
    private var minMs=160
    private var deadline=Long.MAX_VALUE
    private var awaitingCommand=false
    var needsReply=false
        private set
    var finished=true
        private set

    private var prefix=ShortArray(0)
    private var firstSpeech=0
    var heard=false
        private set
    fun start(follow:Boolean, afterWake:Boolean=false, seconds:Int=8, tail:ShortArray=ShortArray(0), followDeadline:Long=Long.MAX_VALUE, afterReply:Boolean=false) {
        reset()
        detector.start()
        frames=0
        minMs=ConversationPolicy.minSpeechMs(follow,afterWake,afterReply)
        deadline=followDeadline
        awaitingCommand=afterWake && !follow
        waitFrames=seconds.coerceIn(1,20)*50
        heard=false
        prefix=tail
        finished=false
    }

    fun reset(){
        prefix.fill(0);prefix=ShortArray(0)
        needsReply=false
        awaitingCommand=false
        detector.reset()
        finished=true
    }

    fun accept(frame:ShortArray):ByteArray? {
        if(finished)return null
        require(frame.size==320)
        // Frame counting alone extends the window on devices that process audio slowly.
        if(ConversationPolicy.expired(android.os.SystemClock.elapsedRealtime(),deadline,heard)){
            reset()
            return null
        }
        frames++
        val chunk=detector.accept(frame)
        if(chunk!=null){
            val lead=if(detector.startSample<3200)prefix else ShortArray(0)
            val result=if(chunk.size in 2560..240000 && chunk.size+lead.size<=240000 &&
                ConversationPolicy.hasSpeechBody(chunk,minMs))
                wav(chunk,lead) else null
            reset()
            return result
        }
        // Only a fresh keyword can trigger the local acknowledgement. Once VAD
        // hears speech, never interrupt it, even during a pause before finalization.
        if(!heard && detector.detected){heard=true;firstSpeech=frames}
        if(awaitingCommand){
            if(detector.detected) awaitingCommand=false
            else if(frames>=45){ // 900 ms
                reset()
                needsReply=true
                return null
            }
        }
        // Never submit a truncated command or an unfinished negative correction.
        if((heard && frames-firstSpeech>=750) || (frames>=waitFrames && !heard))reset()
        return null
    }

    fun release()=reset()

    private fun wav(samples:FloatArray,lead:ShortArray):ByteArray {
        val size=2*(samples.size+lead.size)
        val b=ByteBuffer.allocate(44+size).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt(size+36).put("WAVEfmt ".toByteArray())
            .putInt(16).putShort(1).putShort(1).putInt(16000).putInt(32000)
            .putShort(2).putShort(16).put("data".toByteArray()).putInt(size)
        for(sample in lead)b.putShort(sample)
        for(sample in samples)b.putShort((sample*32768).toInt().coerceIn(-32768,32767).toShort())
        return b.array()
    }
}
