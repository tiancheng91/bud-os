import com.k2fsa.sherpa.onnx.*
fun main() {
    // Match the app lifecycle: ONNX thread-local destructors must run before VM teardown.
    val worker = java.util.concurrent.FutureTask { runSpotter() }
    val thread = Thread(worker, "bud-kws")
    thread.start()
    thread.join()
    worker.get()
}
private fun runSpotter() {
    val cfg=KeywordSpotterConfig()
    cfg.modelConfig.apply {
        numThreads=1
        provider="cpu"
        tokens="kws/tokens.txt"
        transducer.encoder="kws/encoder-epoch-13-avg-2-chunk-8-left-64.int8.onnx"
        transducer.decoder="kws/decoder-epoch-13-avg-2-chunk-8-left-64.onnx"
        transducer.joiner="kws/joiner-epoch-13-avg-2-chunk-8-left-64.int8.onnx"
    }
    cfg.keywordsFile="kws/keywords.txt"
    cfg.numTrailingBlanks=1
    cfg.keywordsScore=1.5f
    cfg.keywordsThreshold=.25f
    val k=KeywordSpotter(null,cfg)
    System.err.println("KWS created")
    val s=k.createStream("")
    var n=0
    repeat(50) {
        s.acceptWaveform(FloatArray(320),16000)
        while(k.isReady(s)) {
            k.decode(s)
            check(k.getResult(s).keyword.isEmpty())
            n++
        }
    }
    s.release()
    // Fixed, synthetic "你好芽芽" fixture. No microphone or network required.
    val spoken=k.createStream("")
    val pcm=java.nio.ByteBuffer.wrap(java.io.File("wake.pcm").readBytes())
        .order(java.nio.ByteOrder.LITTLE_ENDIAN).asShortBuffer()
    val frames=FloatArray(8000+pcm.remaining()+16000)
    for(i in 0 until pcm.remaining()) frames[8000+i]=pcm.get()/32768f
    var found=false
    for(i in frames.indices step 320){
        spoken.acceptWaveform(frames.copyOfRange(i,minOf(frames.size,i+320)),16000)
        while(k.isReady(spoken))k.decode(spoken)
        if(k.getResult(spoken).keyword=="你好芽芽"){found=true;break}
    }
    spoken.release()
    check(found){"failed to spot synthetic keyword"}
    System.err.println("PASS 你好芽芽")
    System.err.println("KWS stream released")
    k.release()
    check(n>0)
    System.err.println("KWS JNI PASS 50 frames $n decodes after explicit release")
    System.err.flush()
}
