package net.appsvc.bud.voice

import java.util.Locale

/** DeepSeek Flash, 2026-12-26. Show a range instead of guessing peak hours and holidays. */
internal data class Usage(
    val turns: Long = 0, val stories: Long = 0,
    val seconds: Long = 0, val characters: Long = 0,
    val uncached: Long = 0, val cached: Long = 0, val output: Long = 0,
    val missing: Long = 0
) {
    val input get() = uncached + cached
    val speechCost get() = seconds * 0.39 / 3600 + characters * 1.5 / 10000
    val textCost get() = (uncached + cached * 0.02 + output * 4.0) / 1_000_000

    fun estimate(): String {
        fun money(value: Double) = String.format(Locale.CHINA, "¥%.4f", value)
        val low = money(speechCost + textCost)
        val high = money(speechCost + 2 * textCost)
        if (missing > 0 && speechCost + textCost == 0.0) return "暂无估价"
        return if (low == high) low else "$low ～ $high"
    }
}
