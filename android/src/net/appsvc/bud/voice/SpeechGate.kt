package net.appsvc.bud.voice

import android.content.res.AssetManager
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Only used during an explicitly opened question or follow-up window. */
internal class SpeechGate(assets:AssetManager, threshold:Float) {
    private val detector=Vad(assets,VadModelConfig().apply {
        numThreads=1
        sampleRate=16000
        tenVadModelConfig.apply {
            model="kws/ten-vad.onnx"
            windowSize=256
            this.threshold=threshold
            minSpeechDuration=.16f
            minSilenceDuration=.64f
            maxSpeechDuration=16f
        }
    })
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
        detector.clear()
        detector.reset()
        finished=true
    }

    fun accept(frame:FloatArray):ByteArray? {
        if(finished)return null
        require(frame.size==320)
        // Frame counting alone extends the window on devices that process audio slowly.
        if(ConversationPolicy.expired(android.os.SystemClock.elapsedRealtime(),deadline,heard)){
            reset()
            return null
        }
        frames++
        detector.acceptWaveform(frame)
        if(!detector.empty()){
            val chunk=detector.front()
            val lead=if(chunk.start<3200)prefix else ShortArray(0)
            val result=if(chunk.samples.size in 2560..240000 && chunk.samples.size+lead.size<=240000 &&
                ConversationPolicy.hasSpeechBody(chunk.samples,minMs))
                wav(chunk.samples,lead) else null
            reset()
            return result
        }
        // Only a fresh keyword can trigger the local acknowledgement. Once VAD
        // hears speech, never interrupt it, even during a pause before finalization.
        if(!heard && detector.isSpeechDetected()){heard=true;firstSpeech=frames}
        if(awaitingCommand){
            if(detector.isSpeechDetected()) awaitingCommand=false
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

    fun release()=detector.release()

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
