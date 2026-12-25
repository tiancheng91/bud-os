package net.appsvc.bud.playback

/** Elapsed realtime only. A parent's fixed bedtime overrides both charging and activity. */
class Clock(now:Long, minutes:Int=15) {
    private var idleMs=minutes.coerceIn(1,120)*60_000L
    private var idle=now+idleMs
    private var plugged=false
    private var timer:Long?=null
    private var grace=0L
    var display=now+30_000L
        private set
    val deadline get()=timer ?: if(plugged)Long.MAX_VALUE else maxOf(idle,grace)
    val timerActive get()=timer!=null
    fun remaining(now:Long)=timer?.let{((it-now+59999).coerceAtLeast(0)/60000).toInt()} ?: 0
    fun timer(now:Long, minutes:Int){
        require(minutes in 0..240)
        timer=if(minutes==0)null else now+minutes*60_000L
        idle=now+idleMs
        grace=0
    }
    fun configure(now:Long, minutes:Int, charging:Boolean) {
        val ms=minutes.coerceIn(1,120)*60_000L
        if(ms!=idleMs || (plugged && !charging))idle=now+ms
        idleMs=ms
        plugged=charging
    }
    fun touch(now:Long){ display=now+30000; validSpeech(now) }
    fun validSpeech(now:Long){if(!expired(now)){idle=now+idleMs;grace=0}}
    // One bounded allowance for speech already in progress, never for a keyword alone.
    fun speaking(now:Long){
        if(timer==null && !plugged && now<idle && grace==0L && idle-now<25000)grace=idle+25000
    }
    fun finishSpeech(){grace=0}
    fun expired(now:Long)=now>=deadline
    fun nextDelay(now:Long,audible:Boolean,saveAt:Long?):Long {
        val left=deadline-now
        if(left<=0)return 0
        val fade=if(!audible)left else if(left<=3000)minOf(left,200) else left-3000
        return minOf(600_000L.takeIf{plugged && timer==null} ?: Long.MAX_VALUE,
            fade, saveAt?.let{(it-now).coerceAtLeast(1)} ?: Long.MAX_VALUE)
    }
    fun gain(now:Long)=((deadline-now)/3000f).coerceIn(0f,1f)
}
