import com.k2fsa.sherpa.onnx.*
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
fun main(args:Array<String>) {
 val t=java.util.concurrent.FutureTask {
   val cfg=VadModelConfig()
   cfg.numThreads=1
   cfg.sampleRate=16000
   val ten=args[0]=="ten"
   if(ten)cfg.tenVadModelConfig.apply{model="ten-vad.onnx";windowSize=256;threshold=.5f;minSilenceDuration=.64f;minSpeechDuration=.16f;maxSpeechDuration=16f}
   else cfg.sileroVadModelConfig.apply{model="silero_vad.onnx";windowSize=512;threshold=.5f;minSilenceDuration=.64f;minSpeechDuration=.16f;maxSpeechDuration=16f}
   val vad=Vad(null,cfg)
   for (name in listOf("silent","click","speech")) {
    vad.reset()
    val voice=FloatArray(16_000*5)
    if(name=="click")for(i in 3200..3519)voice[i]=if(i%2==0).75f else -.75f
    if(name=="speech"){
      val data=ByteBuffer.wrap(File("speech.wav").readBytes()).order(ByteOrder.LITTLE_ENDIAN)
      data.position(44)
      var i=6400
      while(data.remaining()>1){ val v=data.short/32768f;voice[i++]=v;voice[i++]=v }
    }
    val start=System.nanoTime()
    var n=0
    for (j in 0 until voice.size step 320) {
      vad.acceptWaveform(voice.copyOfRange(j,j+320))
      if(!vad.empty()){val seg=vad.front();n++;println("segment ${seg.start} ${seg.samples.size}");vad.pop()}
    }
    println("${args[0]} $name segments=$n ms="+(System.nanoTime()-start)/1000000)
   }
   vad.release()
 }
 Thread(t).start()
 t.get()
}
