package net.appsvc.bud.playback

/** Percentages are slider positions, not a measure of sound pressure. */
internal object VolumeScale {
    fun index(percent:Int, max:Int, cap:Int):Int =
        minOf((percent.coerceIn(0,100)*max+50)/100,cap.coerceIn(0,100)*max/100)

    fun percent(index:Int,max:Int)=if(max<=0)0 else (100*index+max/2)/max

    fun gain(system:Boolean,index:Int,max:Int,cap:Int,level:Int):Float {
        val local=level.coerceIn(0,100)/100f
        if(!system || max<=0)return minOf(local,cap/100f)
        val limit=max*cap/100
        // Full track gain within the stream limit. Attenuate external overshoot locally.
        return if(limit==0)0f else if(index<=limit)local else local*limit/index
    }
}
