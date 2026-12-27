package net.appsvc.bud.voice

import java.io.InputStream

internal class YaYaWake(input: InputStream) : WakeEngine {
    private val detector = YaYaDetector(input)
    override fun accept(frame: ShortArray) = detector.accept(frame) >= .90f
    override fun reset() = detector.reset()
    override fun close() = reset()
}
