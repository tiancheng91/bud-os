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
    private var awaitingCommand=false
    var needsReply=false
        private set
    var finished=true
        private set

    fun start(follow:Boolean, afterWake:Boolean=false) {
        reset()
        frames=0
        awaitingCommand=afterWake && !follow
        waitFrames=if(follow)400 else 250
        finished=false
    }

    fun reset(){
        needsReply=false
        awaitingCommand=false
        detector.clear()
        detector.reset()
        finished=true
    }

    fun accept(frame:FloatArray):ByteArray? {
        if(finished)return null
        require(frame.size==320)
        frames++
        detector.acceptWaveform(frame)
        if(!detector.empty()){
            val samples=detector.front().samples
            reset()
            if(samples.size !in 2560..240000)return null
            return wav(samples)
        }
        // Only a fresh keyword can trigger the local acknowledgement. Once VAD
        // hears speech, never interrupt it, even during a pause before finalization.
        if(awaitingCommand){
            if(detector.isSpeechDetected()) awaitingCommand=false
            else if(frames>=50){ // 50 x 20ms
                reset()
                needsReply=true
                return null
            }
        }
        // Never submit a truncated command or an unfinished negative correction.
        if(frames>=750 || (frames>=waitFrames && !detector.isSpeechDetected()))reset()
        return null
    }

    fun release()=detector.release()

    private fun wav(samples:FloatArray):ByteArray {
        val size=2*samples.size
        val b=ByteBuffer.allocate(44+size).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt(size+36).put("WAVEfmt ".toByteArray())
            .putInt(16).putShort(1).putShort(1).putInt(16000).putInt(32000)
            .putShort(2).putShort(16).put("data".toByteArray()).putInt(size)
        for(sample in samples)b.putShort((sample*32768).toInt().coerceIn(-32768,32767).toShort())
        return b.array()
    }
}
