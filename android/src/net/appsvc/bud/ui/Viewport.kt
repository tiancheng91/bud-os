package net.appsvc.bud.ui

import kotlin.math.roundToInt

/** Breakpoints use available space, including system insets. Only illustrations scale to fill. */
internal class Viewport(val width: Int, val height: Int, density: Float) {
    init { require(width > 0 && height > 0 && density > 0) }
    // Some learning machines report a phone density for a fraction of its pixel count.
    val unit = minOf(density, minOf(width,height)/240f, maxOf(width,height)/320f)
        .let { minOf(it * 1.32f, maxOf(it, minOf(width,height)/460f)) }
    val wide = width >= height * 1.18f
    val compact = height / unit < 530 || width / unit < 310
    val short = height / unit < 385
    val showShortcuts = height / unit >= if (wide) 350 else 510
    val margin = dp(if (compact) 11 else 19)
    val touch = dp(if (short) 40 else 48)
    val header = minOf(dp(74), maxOf(touch,(height * .085f).roundToInt()))
    // Keep room for cover, playback controls and a readable track row.
    val splitContent = wide && width >= dp(440)
    val railWidth = if (splitContent) (width*.30f).roundToInt().coerceIn(dp(154),dp(226)) else 0
    val heroWidth = if (wide) (width * .46f).roundToInt() else width
    val heroHeight = if (wide) height else (height * if (compact) .50f else .54f).roundToInt()
    fun dp(value:Int) = (value*unit).roundToInt()
}
