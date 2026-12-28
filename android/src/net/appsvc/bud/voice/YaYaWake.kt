package net.appsvc.bud.voice

import java.io.InputStream

internal class YaYaWake(input: InputStream, private val threshold: Float) : WakeEngine {
    private val detector = YaYaDetector(input)
    override fun accept(frame: ShortArray) = detector.accept(frame) >= threshold
    override fun reset() = detector.reset()
    override fun close() = reset()
}
