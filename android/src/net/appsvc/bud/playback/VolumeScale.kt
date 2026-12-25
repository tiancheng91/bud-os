package net.appsvc.bud.playback

/** Percentages are slider positions, not a measure of sound pressure. */
internal object VolumeScale {
    fun index(percent:Int, max:Int, cap:Int):Int =
        minOf((percent.coerceIn(0,100)*max+50)/100,cap.coerceIn(0,100)*max/100)

    fun percent(index:Int,max:Int)=if(max<=0)0 else (100*index+max/2)/max

    // If an external control has raised volume above the child limit, allow lowering
    // without making a request to increase unexpectedly lower the system volume.
    fun limit(current:Int, requested:Int, ceiling:Int):Int =
        requested.coerceIn(0,maxOf(current,ceiling))
}
