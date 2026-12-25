package net.appsvc.bud.voice

/** Single recorder thread. Keep 600 ms around a keyword; never feed history alone to VAD. */
internal class WakeBuffer {
    private val ring=ShortArray(9600)
    private var next=0
    private var size=0
    private var retained=0
    fun append(frame:ShortArray){
        frame.copyInto(ring,next)
        next=(next+frame.size)%ring.size
        size=minOf(ring.size,size+frame.size)
        if(retained>0)retained=minOf(size,retained+frame.size)
    }
    fun keyword(){
        // Limit pre-keyword spill. The remaining capacity bridges the dispatch/echo guard.
        retained=minOf(size,3200)
    }
    fun take():ShortArray {
        val start=(ring.size+next-retained)%ring.size
        val tail=ShortArray(retained){ring[(start+it)%ring.size]}
        clear()
        return tail
    }
    fun clear(){if(size>0)ring.fill(0);next=0;size=0;retained=0}
}
