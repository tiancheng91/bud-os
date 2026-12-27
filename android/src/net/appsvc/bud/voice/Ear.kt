package net.appsvc.bud.voice

import net.appsvc.bud.device.DeviceProfile

import android.content.res.AssetManager
import android.media.*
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
    @Volatile var requestedModel = WakeModel.SHERPA
    @Volatile var suppressWake=false
    @Volatile var standbyTrial: KwsTrial? = null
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
    @Synchronized fun listen(id: Long, follow: Boolean, afterWake: Boolean, timeout:Int=8, afterReply:Boolean=false) {
        seconds=timeout
        followDeadline=android.os.SystemClock.elapsedRealtime()+timeout.coerceIn(1,20)*1000L
        level = 0f
        captureId = id
        mode = when { follow -> "follow"; afterWake -> "command"; afterReply -> "afterReply"; else -> "start" }
    }
    @Volatile private var storyReply: (() -> Unit)? = null
    @Synchronized fun reset() { storyReply=null; captureId=0L; mode = "wake" }
    @Synchronized fun interruptible(id:Long){captureId=id;mode="interrupt"}
    @Synchronized fun duringStory(callback: (() -> Unit)?) {
        storyReply=callback
        // Local story prompts still accept a keyword while playing or waiting.
    }
    // A slow decode must never overwrite a newer command or tag an old hit
    // with a new narrator's turn. Switch to the tail buffer exactly once.
    @Synchronized private fun claimKeyword(state: String, id: Long): Boolean {
        if (!alive.get() || suppressWake || mode != state || captureId != id) return false
        mode = "bridge"
        return true
    }
    @Synchronized private fun advance(from:String, id:Long, next:String):Boolean {
        if (!alive.get() || mode!=from || captureId!=id) return false
        mode=next
        return true
    }
    fun close() {
        alive.set(false)
        runCatching { record?.stop() }
    }
    @android.annotation.SuppressLint("MissingPermission")
    fun run() {
        var active: WakeEngine? = null
        var gate:SpeechGate?=null
        var aec:AudioEffect?=null
        var ns:AudioEffect?=null
        val tail=WakeBuffer()
        try {
            if (!alive.get()) return
            var model = requestedModel
            var engine = WakeEngine.open(assets, model)
            active = engine
            val preRollFrame = ShortArray(320)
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
            val silence = if (device.id == "d10") KwsSilenceGate() else null
            var previousTrial: KwsTrial? = null
            var previousMode=""
            var previousId=0L
            while(alive.get()) {
                var offset=0
                while (offset<320 && alive.get()) {
                    val n=r.read(frame,offset,320-offset)
                    check(n>0)
                    offset+=n
                }
                if (!alive.get()) break
                if (storyReply==null || mode!="wake") responseFrames=0
                val state=mode
                val id=captureId
                val selected = requestedModel
                if (selected != model && (state == "wake" || state == "interrupt")) {
                    active = null
                    engine.close()
                    engine = WakeEngine.open(assets, selected)
                    active = engine
                    model = selected
                    tail.clear()
                    silence?.reset()
                    muted = false
                }
                if((previousMode!=state || previousId!=id) && (state=="wake" || state=="interrupt")){
                    tail.clear()
                    engine.reset()
                }
                val trial = if (state=="wake" && !suppressWake && storyReply==null) standbyTrial else null
                if (previousTrial !== trial) {
                    silence?.reset()
                    previousTrial = trial
                }
                previousMode=state
                previousId=id
                when(state) {
                    "bridge" -> tail.append(frame)
                    "wake","interrupt" -> {
                        if(!gate.finished)gate.reset()
                        // An optional local reply measures energy only. A keyword cancels
                        // both the question and its acknowledgement, even mid-clip.
                        val reply=storyReply
                        if (reply!=null && state=="wake") {
                            var energy=0
                            for (x in frame) energy+=abs(x.toInt())
                            responseFrames=if(energy>320*device.responseThreshold) responseFrames+1 else 0
                            if (responseFrames==10 && storyReply===reply) reply()
                        }
                        if(suppressWake){
                            tail.clear()
                            if(!muted)engine.reset()
                            muted=true
                            continue
                        }
                        muted=false
                        var hit = false
                        if (trial != null) {
                            val replay = if (trial.enabled && silence != null) silence.step(frame) else 0
                            trial.count(replay)
                            if (replay < 0) {
                                tail.append(frame)
                                continue
                            }
                            if (replay > 0) {
                                // A long silence separates utterances. Never decode an old
                                // partial keyword across that gap or replay into the VAD.
                                if (replay == 30) engine.reset()
                                for (back in replay downTo 1) {
                                    if (tail.copyFrame(back, preRollFrame) && engine.accept(preRollFrame)) {
                                        hit = true
                                        break
                                    }
                                }
                                preRollFrame.fill(0)
                            }
                        }
                        tail.append(frame)
                        if (hit || engine.accept(frame)) {
                            engine.reset()
                            if (model != requestedModel || !claimKeyword(state,id)) continue
                            trial?.hit()
                            tail.keyword()
                            if(state=="interrupt")signal("interrupt",null,id)
                            else signal("wake",null,null)
                        }
                    }
                    "start","follow","command","afterReply","capture" -> {
                        if(state!="capture"){
                            activeId=id
                            gate.start(state=="follow",state=="command",seconds,
                                if(state=="command")tail.take() else ShortArray(0),followDeadline,afterReply=state=="afterReply")
                            tail.clear()
                            if(!advance(state,id,"capture"))continue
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
                        if(gate.finished && advance("capture",activeId,"busy")){
                            engine.reset()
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
            active?.close()
        }
    }
}
