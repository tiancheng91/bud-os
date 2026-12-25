package net.appsvc.bud.voice

import net.appsvc.bud.device.DeviceProfile

import android.content.res.AssetManager
import android.media.*
import com.k2fsa.sherpa.onnx.*
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AudioEffect
import android.media.audiofx.NoiseSuppressor
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

/** One recorder. No standby samples cross the JNI agent boundary or reach disk. */
internal class Ear(private val assets: AssetManager, private val device: DeviceProfile, private val signal: (String, ByteArray?, Long?) -> Unit) {
    private val alive = AtomicBoolean(true)
    @Volatile private var mode = "wake"
    @Volatile private var record: AudioRecord? = null
    @Volatile var suppressWake=false
    private fun attach(create:()->AudioEffect?):AudioEffect? {
        val effect=runCatching(create).getOrNull() ?: return null
        if(runCatching{effect.enabled || effect.setEnabled(true)==AudioEffect.SUCCESS}.getOrDefault(false))return effect
        runCatching{effect.release()}
        return null
    }
    @Volatile var echoCancellation=false
        private set
    @Volatile var level = 0f
        private set
    @Volatile private var captureId = 0L
    @Volatile private var seconds=8
    @Volatile private var followDeadline=Long.MAX_VALUE
    fun listen(id: Long, follow: Boolean, afterWake: Boolean, timeout:Int=8) {
        seconds=timeout
        followDeadline=if(follow) android.os.SystemClock.elapsedRealtime()+timeout*1000L else Long.MAX_VALUE
        level = 0f
        captureId = id
        mode = when { follow -> "follow"; afterWake -> "command"; else -> "start" }
    }
    @Volatile private var storyReply: (() -> Unit)? = null
    fun reset() { storyReply=null; mode = "wake" }
    fun busy(){mode="busy"}
    fun interruptible(id:Long){captureId=id;mode="interrupt"}
    fun duringStory(callback: (() -> Unit)?) {
        storyReply=callback
        mode=if(callback==null) "busy" else "reply"
    }
    fun close() {
        alive.set(false)
        runCatching { record?.stop() }
    }
    private fun spotter(): KeywordSpotter {
        val cfg = KeywordSpotterConfig()
        cfg.modelConfig.apply {
            numThreads = 1
            provider = "cpu"
            tokens = "kws/tokens.txt"
            transducer.encoder = "kws/encoder-epoch-13-avg-2-chunk-8-left-64.int8.onnx"
            transducer.decoder = "kws/decoder-epoch-13-avg-2-chunk-8-left-64.onnx"
            transducer.joiner = "kws/joiner-epoch-13-avg-2-chunk-8-left-64.int8.onnx"
        }
        cfg.keywordsFile = "kws/keywords.txt"
        cfg.numTrailingBlanks = 1
        cfg.keywordsScore = 1.5f
        cfg.keywordsThreshold = .25f
        return KeywordSpotter(assets,cfg)
    }
    @android.annotation.SuppressLint("MissingPermission")
    fun run() {
        var kws: KeywordSpotter? = null
        var stream: OnlineStream? = null
        var gate:SpeechGate?=null
        var aec:AudioEffect?=null
        var ns:AudioEffect?=null
        val tail=WakeBuffer()
        try {
            if (!alive.get()) return
            kws=spotter()
            stream=kws.createStream("")
            gate=SpeechGate(assets,device.vadThreshold)
            val min=AudioRecord.getMinBufferSize(16000,AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT)
            check(min>0)
            val r=AudioRecord(device.source,16000,
                AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT,maxOf(min*2,device.bufferBytes))
            record=r
            if (!alive.get()) return
            aec=attach{if(AcousticEchoCanceler.isAvailable())AcousticEchoCanceler.create(r.audioSessionId) else null}
            echoCancellation=aec!=null
            ns=attach{if(NoiseSuppressor.isAvailable())NoiseSuppressor.create(r.audioSessionId) else null}
            r.startRecording()
            check(r.recordingState==AudioRecord.RECORDSTATE_RECORDING)
            signal("ready",null,null)
            val frame=ShortArray(320)
            val samples=FloatArray(320)
            var muted=false
            var activeId=0L
            var responseFrames=0
            var previousMode=""
            while(alive.get()) {
                var offset=0
                while (offset<320 && alive.get()) {
                    val n=r.read(frame,offset,320-offset)
                    check(n>0)
                    offset+=n
                }
                if (!alive.get()) break
                if (mode!="reply") responseFrames=0
                val state=mode
                if(previousMode!=state && (state=="wake" || state=="interrupt")){
                    tail.clear()
                    kws.reset(stream)
                }
                previousMode=state
                when(state) {
                    "reply" -> {
                        // Detect sustained sound only, no WAV buffering, ASR, or tool inputs.
                        var energy=0
                        for (x in frame) energy+=abs(x.toInt())
                        responseFrames=if(energy>320*device.responseThreshold) responseFrames+1 else 0
                        if(responseFrames>=10){
                            val callback=storyReply
                            if(callback!=null && mode=="reply" && responseFrames==10)callback()
                        }
                    }
                    "bridge" -> tail.append(frame)
                    "wake","interrupt" -> {
                        if(!gate.finished)gate.reset()
                        if(suppressWake && state=="wake"){
                            tail.clear()
                            if(!muted)kws.reset(stream)
                            muted=true
                            continue
                        }
                        muted=false
                        tail.append(frame)
                        for(i in frame.indices) samples[i]=frame[i]/32768f
                        stream.acceptWaveform(samples,16000)
                        while(kws.isReady(stream)) {
                            kws.decode(stream)
                            if(kws.getResult(stream).keyword.isNotEmpty()){
                                kws.reset(stream)
                                if(mode!=state)break
                                tail.keyword()
                                mode="bridge"
                                if(state=="interrupt")signal("interrupt",null,captureId)
                                else signal("wake",null,null)
                                break
                            }
                        }
                    }
                    "start","follow","command","capture" -> {
                        if(state!="capture"){
                            activeId=captureId
                            gate.start(state=="follow",state=="command",seconds,
                                if(state=="command")tail.take() else ShortArray(0),followDeadline)
                            tail.clear()
                            if(mode!=state || activeId!=captureId)continue
                            mode="capture"
                        }
                        var energy = 0
                        for (i in frame.indices) {
                            samples[i] = frame[i]/32768f
                            energy += abs(frame[i].toInt())
                        }
                        val loudness = (energy / (320f * 2400f)).coerceAtMost(1f)
                        level = maxOf(loudness, level * .84f)
                        val heard=gate.heard
                        val speech=gate.accept(samples)
                        if(!heard && gate.heard)signal("speech",null,activeId)
                        if(gate.finished && mode=="capture" && alive.get()){
                            mode="busy"
                            kws.reset(stream)
                            when {
                                speech!=null -> signal("wav",speech,activeId)
                                gate.needsReply -> signal("ack",null,activeId)
                                else -> signal("quiet",null,activeId)
                            }
                        }
                    }
                }
            }
        } catch (_: Throwable) {
            if(alive.get()) signal("failed",null,null)
        } finally {
            tail.clear()
            runCatching { record?.stop() }
            runCatching{aec?.release()}
            runCatching{ns?.release()}
            gate?.release()
            record?.release()
            record=null
            stream?.release()
            kws?.release()
        }
    }
}
