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
    // Read-only KWS pre-roll. Never extend the tail reserved for direct commands.
    fun copyFrame(back: Int, dest: ShortArray): Boolean {
        require(dest.size == 320)
        if (back !in 1..(size / 320)) return false
        val index = (next + ring.size - back * 320) % ring.size
        ring.copyInto(dest, 0, index, index + 320)
        return true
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
