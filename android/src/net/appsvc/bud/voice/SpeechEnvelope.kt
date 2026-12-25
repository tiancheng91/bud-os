package net.appsvc.bud.voice

import kotlin.math.abs

/** 32 bins of 50 ms. Only levels survive a write, never the PCM. */
internal class SpeechEnvelope {
    private val levels=FloatArray(32)
    private val bucket=1200
    private var frames=0
    private var sum=0
    private var count=0
    fun clear(){frames=0;sum=0;count=0;levels.fill(0f)}
    fun append(pcm:ByteArray, offset:Int, size:Int){
        val end=frames+size/2
        var index=offset
        while(frames<end){
            val slot=(frames/bucket)%levels.size
            val n=minOf(end-frames,bucket-frames%bucket)
            val stop=index+n*2
            var i=index
            while(i<stop){
                sum+=abs((pcm[i].toInt() and 255) or (pcm[i+1].toInt() shl 8))
                count++
                i+=16
            }
            levels[slot]=(sum/(count*3600f)).coerceIn(0f,1f)
            index=stop
            frames+=n
            if(frames%bucket==0){sum=0;count=0}
        }
    }
    fun at(position:Int):Float {
        if(position !in 0 until frames || (frames-1)/bucket-position/bucket>=levels.size)return 0f
        return levels[(position/bucket)%levels.size]
    }
}
