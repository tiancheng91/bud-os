package net.appsvc.bud.voice

import android.content.res.AssetManager
import com.k2fsa.sherpa.onnx.KeywordSpotter
import com.k2fsa.sherpa.onnx.KeywordSpotterConfig

/** Owned by the recorder thread. Exactly one active wake model. */
internal interface WakeEngine {
    fun accept(frame: ShortArray): Boolean
    fun reset()
    fun close()

    companion object {
        fun open(assets: AssetManager, model: WakeModel): WakeEngine = when (model) {
            WakeModel.SHERPA -> SherpaWake(assets)
            WakeModel.YAYA_E45 ->
                YaYaWake(assets.open(requireNotNull(model.asset)), requireNotNull(model.threshold))
        }
    }
}

private class SherpaWake(assets: AssetManager) : WakeEngine {
    private val kws = spotter(assets)
    private val stream = try { kws.createStream("") } catch (error: Throwable) {
        kws.release()
        throw error
    }
    private val samples = FloatArray(320)

    override fun reset() { kws.reset(stream) }
    override fun close() { try { stream.release() } finally { kws.release() } }
    override fun accept(frame: ShortArray): Boolean {
        for (i in frame.indices) samples[i] = frame[i] / 32768f
        stream.acceptWaveform(samples,16000)
        while (kws.isReady(stream)) {
            kws.decode(stream)
            if (kws.getResult(stream).keyword.isNotEmpty()) return true
        }
        return false
    }

    private fun spotter(assets: AssetManager): KeywordSpotter {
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
}
