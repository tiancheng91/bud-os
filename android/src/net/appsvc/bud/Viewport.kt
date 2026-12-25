package net.appsvc.bud

import kotlin.math.roundToInt

/** The prototype uses logical coordinates. The window size comes from Android. */
internal class Viewport(width:Int, height:Int, contain:Boolean) {
    private val scale = minOf(width/240f, height/320f)
    private val sx = if(contain) scale else width/240f
    private val sy = if(contain) scale else height/320f
    fun x(value:Int) = (value*sx).roundToInt()
    fun y(value:Int) = (value*sy).roundToInt()
    val left = (width-x(240))/2
    val top = (height-y(320))/2
}
