@file:Suppress("DEPRECATION")
package net.appsvc.bud

import net.appsvc.bud.reminders.Reminders

import net.appsvc.bud.catalog.CatalogTags
import net.appsvc.bud.catalog.Library
import net.appsvc.bud.catalog.Listening
import net.appsvc.bud.catalog.Song
import net.appsvc.bud.catalog.completeMetadata
import net.appsvc.bud.catalog.recommend
import net.appsvc.bud.catalog.selectMusic
import net.appsvc.bud.device.DeviceProfile
import net.appsvc.bud.playback.Clock
import net.appsvc.bud.playback.Snapshot
import net.appsvc.bud.playback.StoryInteraction
import net.appsvc.bud.playback.VolumeController
import net.appsvc.bud.voice.ConversationPolicy
import net.appsvc.bud.voice.Phase
import net.appsvc.bud.voice.Ear
import net.appsvc.bud.voice.VoiceProfile
import net.appsvc.bud.voice.VoiceOutput

import android.app.*
import android.content.*
import android.content.pm.ServiceInfo
import android.media.*
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.net.Uri
import android.os.*
import android.os.SystemClock.elapsedRealtime as now
import java.util.concurrent.Executors
import mobile.*
import org.json.JSONObject

/** Main looper serializes playback, timers and command receipts. Bindings only expose local UI state. */
class Session: Service() {
    inner class Local: Binder() { val session get() = this@Session }
    private val h=Handler(Looper.getMainLooper())
    private val io=Executors.newSingleThreadExecutor()
    private val worker=Executors.newSingleThreadExecutor()
    private val recorder=Executors.newSingleThreadExecutor()
    internal val conversations by lazy { net.appsvc.bud.parent.ConversationHistory(this,io,h) }
    private val db by lazy { Library(this) }
    val prefs by lazy { getSharedPreferences("bud",0) }
    private val am by lazy { getSystemService(AudioManager::class.java) }
    private val lock by lazy { getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"bud:session").apply { setReferenceCounted(false) } }
    private val media by lazy { MediaSession(this,"BudOS") }
    private val snapshot=Snapshot()
    private var clock=Clock(now())
    internal val device by lazy { DeviceProfile(assets) }
    val screenMicOnly get()=prefs.getBoolean("screenMicOnly",device.screenMicOnly)
    val idleMinutes get()=prefs.getInt("idleMinutes",device.idleMinutes).coerceIn(1,120)
    fun setIdleMinutes(value:Int){
        require(value in 1..120)
        prefs.edit().putInt("idleMinutes",value).apply()
        applyPowerPolicy()
    }

    private var visible=false
    private var dark=false
    private val timerMuted get()=clock.timerActive && prefs.getBoolean("timerMuteMic",false)
    val sleepRemainingMinutes get()=clock.remaining(now())
    fun setSleepTimer(minutes:Int){
        require(minutes in listOf(0,15,30,45,60))
        clock.timer(now(),minutes)
        applyPowerPolicy()
    }
    fun visibility(foreground:Boolean, dim:Boolean){
        visible=foreground
        dark=dim
        if(foreground && clock.expired(now()) && !asleep)sleep()
        syncMic()
    }
    private fun syncMic(){
        val allowed=prefs.getBoolean("mic",false) && !timerMuted && !(dark && screenMicOnly) &&
            checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)==android.content.pm.PackageManager.PERMISSION_GRANTED
        if(!allowed && ear!=null)microphone(false)
        else if(allowed && visible && !asleep && ear==null)microphone(true)
    }
    private fun updateCharging(){
        val plugged=prefs.getBoolean("stayCharging",false) && getSystemService(BatteryManager::class.java).isCharging
        clock.configure(now(),idleMinutes,plugged)
    }
    fun applyPowerPolicy(){
        updateCharging()
        syncMic()
        updateWakePolicy()
        volume()
        schedule()
        if(foreground)hold()
    }
    private var generation=0L
    private var engine: Engine?=null
    private var narrator: Engine?=null
    var cloudStory=false
        private set
    private var ear: Ear?=null
    @Volatile private var turn=0L
    private var acknowledged=""
    private var completedTurn=-1L
    private var version=0L
    private var player:MediaPlayer?=null
    var story:StoryInteraction?=null;private set
    private var foreground=false
    private var ready=false
    private var autoPlay=false
    private var lastSave=0L
    private var disposed=false
    @Volatile private var scanEpoch=0L
    private val screen=object:BroadcastReceiver(){
        override fun onReceive(context:Context,intent:Intent) {
            if(intent.action==Intent.ACTION_SCREEN_OFF){
                dark=true
                if(screenMicOnly && ear!=null)microphone(false)
            }else if(!asleep){
                updateCharging()
                schedule()
                if(foreground)hold()
            }
        }
    }
    private var queue=listOf<Song>()
    val currentQueue: List<Song> get() = queue
    var repeatOne = false
        private set
    fun toggleRepeat() { repeatOne = !repeatOne; refresh?.invoke() }
    val lastInQueue get()=selected?.uri==queue.lastOrNull()?.uri
    private var history=mutableMapOf<String,Listening>()
    private var counted=false
    private var recommending=false
    private val focus=AudioManager.OnAudioFocusChangeListener { if(it<0) h.post { if(!disposed) pause() } }
    var refresh:(()->Unit)?=null
    @Volatile var songs=listOf<Song>();private set
    var selected:Song?=null;private set
    var playing=false;private set
    var asleep=false;private set
    var status="";private set
    var chat="";private set
    var listening=false;private set
    // Keep the scrubber usable even when we release the decoder on pause.
    private var bookmark = 0
    private var length = 0
    val position get()=if(ready) runCatching { player?.currentPosition ?: bookmark }.getOrDefault(bookmark) else bookmark
    val duration get()=length
    fun seek(ms:Int) {
        val item=selected ?: return
        if(length<=0 || story!=null || asleep)return
        bookmark=ms.coerceIn(0,length-1)
        if(ready)player?.seekTo(bookmark)
        val saved=bookmark
        io.execute { db.save(item,saved) }
    }
    override fun onBind(intent:Intent)=Local()
    override fun onStartCommand(intent:Intent?,flags:Int,id:Int)=START_NOT_STICKY
    override fun onCreate(){
        super.onCreate()
        VoiceProfile.migrate(prefs)
        Reminders.listener = { active ->
            if (active && capturing) endChat()
            updateWakePolicy()
            volume()
        }
        Reminders.restore(applicationContext)
        clock=Clock(now(),idleMinutes)
        media.setCallback(object:MediaSession.Callback(){
            override fun onPlay(){if(!asleep){touch();resume()}}
            override fun onPause(){touch();pause()}
            override fun onSkipToNext(){touch();skip(1)}
            override fun onSkipToPrevious(){touch();skip(-1)}
            override fun onStop(){sleep()}
        },h)
        updateCharging()
        registerReceiver(screen,IntentFilter(Intent.ACTION_SCREEN_OFF).apply{
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
        })
        reload()
        schedule()
    }
    private val tick=object:Runnable {
        override fun run(){
            if(disposed||asleep)return
            val n=now()
            if(clock.expired(n)){sleep();return}
            if(foreground && clock.deadline==Long.MAX_VALUE && n>=renewAt)hold()
            if(playing && n>=lastSave+saveInterval())save()
            if((playing || story!=null || cloudStory) && clock.deadline-n<=3000)volume()
            schedule()
        }
    }
    private fun saveInterval()=if(selected?.category==2)device.storySaveMs else device.musicSaveMs
    private fun schedule(){
        h.removeCallbacks(tick)
        if(asleep || disposed)return
        val write=if(playing)lastSave+saveInterval() else null
        val n=now()
        val wait=clock.nextDelay(n,playing||story!=null||cloudStory,write)
        val renew=if(foreground && clock.deadline==Long.MAX_VALUE)(renewAt-n).coerceAtLeast(1) else Long.MAX_VALUE
        h.postDelayed(tick,minOf(wait,renew))
    }
    private fun reload(root: Uri?=null,cat:Int=0){
        val epoch=scanEpoch
        val current={root==null || epoch==scanEpoch}
        io.execute {
            if(!current())return@execute
            val list=runCatching {
                if(root!=null){
                    if(cat==-1)db.scanRoot(root,current) else db.scan(root,cat,current)
                    runCatching { db.completeMetadata(current) }
                    if(!current())return@execute
                }
                val items=db.songs()
                val last=prefs.getString("last",null)
                val initial=items.find{it.uri==last} ?: items.firstOrNull()
                Triple(items, db.history().toMutableMap(), initial?.let{it to db.position(it)})
            }
            h.post {
                if(disposed)return@post
                if(!current())return@post
                if(list.isSuccess){
                    val (items,stats,initial)=list.getOrThrow()
                    songs=items
                    history=stats
                    if(root!=null && selected!=null) {
                        val replacement=songs.find{it.uri==selected?.uri}
                        if(replacement==null){pause();releasePlayer();bookmark=0;length=0;snapshot.discard();counted=false;promote()}
                        selected=replacement
                    }
                    if(selected==null && initial!=null){
                        selected=initial.first
                        bookmark=initial.second
                    }
                    val byUri=songs.associateBy{it.uri}
                    queue=queue.mapNotNull{byUri[it.uri]}
                    if(queue.isEmpty() || queue.none{it.uri==selected?.uri}){
                        recommending=false
                        queue=songs.filter { it.category==selected?.category }
                    }
                    status=if(root==null) "" else "已扫描 "+songs.count{cat==-1||it.category==cat}+" 项"
                }else status="无法读取，请重新授权目录"
                refresh?.invoke()
            }
        }
    }
    private fun edit(song:Song,write:Library.()->Unit){
        io.execute {
            val result=runCatching { db.write();db.songs() }
            h.post {
                if(disposed)return@post
                val updated=result.getOrNull()
                if(updated==null)status="曲库保存失败"
                else {
                    songs=updated
                    updated.find{it.uri==song.uri}?.let{replacement->
                        if(selected?.uri==song.uri)selected=replacement
                        queue=queue.map{if(it.uri==song.uri)replacement else it}
                    }
                }
                refresh?.invoke()
            }
        }
    }
    fun toggleFavorite() { selected?.let(::toggleFavorite) }
    fun toggleFavorite(item:Song){
        edit(item){setFavorite(item.uri,!item.favorite)}
    }
    internal fun correct(item:Song,tags:CatalogTags){
        edit(item){updateTags(item.uri,tags.album,tags.artist,tags.genre,tags.language,
            tags.contentType,tags.vocal,tags.tempo,tags.scene,tags.question)}
    }
    fun recommendations()=recommend(songs,history,now())
    fun playRecommended():Boolean {
        val items=recommendations()
        if(items.isEmpty())return false
        play(items.first(),items.size,subset=items,radio=true)
        return true
    }
    private fun feedback(skipped:Boolean){
        val uri=selected?.uri ?: return
        val old=history[uri] ?: Listening()
        val time=System.currentTimeMillis()
        history[uri]=if(skipped) old.copy(skips=old.skips+1,lastPlayed=time)
            else old.copy(plays=old.plays+1,lastPlayed=time)
        io.execute { runCatching { db.recordPlay(uri,skipped,time) } }
    }
    private var pendingScan:Runnable?=null
    fun scan(root:Uri,cat:Int){
        if(disposed||asleep)return
        status="正在扫描…"
        if(cat>=0){reload(root,cat);return}
        pendingScan?.let{h.removeCallbacks(it)}
        val job=Runnable{if(!disposed)reload(root,cat)}
        pendingScan=job
        h.postDelayed(job,600)
    }
    fun touch(){
        if(asleep||clock.expired(now())){
            if(!asleep)sleep()
            clock=Clock(now(),idleMinutes);asleep=false;updateCharging()
        }else{
            val fading=clock.gain(now())<1f
            clock.touch(now())
            if(fading)volume()
        }
        schedule()
        if(foreground)hold()
    }
    private var renewAt=0L
    private fun hold(){
        val left=clock.deadline-now()
        if(left>0){
            renewAt=now()+600_000L
            lock.acquire(if(clock.deadline==Long.MAX_VALUE)610_000L else left+1500)
        }
    }
    private fun promote(){
        if(ear==null&&player==null&&story==null&&!cloudStory){
            if(foreground){stopForeground(true);stopSelf();foreground=false}
            if(lock.isHeld)lock.release()
            return
        }
        if(!foreground)startService(Intent(this,Session::class.java))
        val builder=if(Build.VERSION.SDK_INT>=26){
            getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel("bud","芽芽",NotificationManager.IMPORTANCE_LOW))
            Notification.Builder(this,"bud")
        }else Notification.Builder(this)
        val note=builder.setSmallIcon(R.drawable.ic_music).setContentTitle("芽芽")
            .setContentText(if(cloudStory)"芽芽正在讲故事" else if(ear!=null)"本地唤醒已开启" else "本地播放器")
            .setOngoing(true).setContentIntent(PendingIntent.getActivity(this,0,Intent(this,Home::class.java),PendingIntent.FLAG_IMMUTABLE)).build()
        if(Build.VERSION.SDK_INT>=29){
            var types=ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            if(ear!=null && Build.VERSION.SDK_INT>=30)types=types or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            startForeground(7,note,types)
        }else startForeground(7,note)
        foreground=true;hold()
    }
    private fun save(ms:Int=position){
        val item=selected ?: return
        if(!ready)return
        bookmark=ms
        lastSave=now()
        io.execute { db.save(item,ms) }
    }
    private fun releasePlayer(){
        clearIntro()
        h.removeCallbacks(restoreVolume)
        musicScale=1f
        player?.release();player=null;ready=false;playing=false;autoPlay=false
        media.isActive=false
        am.abandonAudioFocus(focus)
    }
    // A parent may be reading instructions aloud or entering credentials.
    // Keep the permission and recorder lifecycle unchanged, but suspend keyword inference.
    private var inParentPanel = false
    internal fun parentPanelVisible(visible: Boolean) {
        inParentPanel = visible
        updateWakePolicy()
        if (visible && chat.isNotEmpty()) endChat()
    }
    private fun updateWakePolicy(){
        ear?.suppressWake=wakeSuppressed
    }
    private fun sync(){
        updateWakePolicy()
        schedule()
        val state=if(playing)PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED
        media.setPlaybackState(PlaybackState.Builder().setActions(PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS).setState(state,position.toLong(),if(playing)1f else 0f).build())
        media.isActive=ready || story!=null
        refresh?.invoke()
    }
    private fun cancelStory(){
        val current=story ?: return
        story=null
        current.close()
        ear?.reset()
    }
    private fun afterStory(item:Song){
        player?.release();player=null;playing=false;autoPlay=false
        ear?.duringStory(null)
        lateinit var prompt:StoryInteraction
        prompt=StoryInteraction(this,h,item,
            gain={voiceGain()},
            ready={
                if(story===prompt){
                    if(listening)ear?.duringStory {h.post{if(story===prompt)answerStory()}}
                    refresh?.invoke()
                }
            },
            next={if(story===prompt)continueStory()})
        story=prompt
        prompt.start()
        sync()
    }
    fun answerStory(){
        val prompt=story ?: return
        if(!prompt.waiting || asleep || clock.expired(now()))return
        ear?.duringStory(null)
        prompt.respond()
        refresh?.invoke()
    }
    fun continueStory(){
        if(story==null)return
        cancelStory()
        if(asleep || disposed || clock.expired(now())){sleep();return}
        val index=queue.indexOfFirst{it.uri==selected?.uri}
        if(index<0 || index==queue.lastIndex){releasePlayer();promote();sync()}
        else skip(1,manual=false)
    }
    fun play(item:Song,remaining:Int=songs.count{it.category==item.category},restore:Boolean=item.category==2,subset:List<Song>?=null,radio:Boolean=false){
        if(asleep||clock.expired(now()))return
        if(cloudStory)endChat()
        cancelStory()
        version++;snapshot.discard()
        save();releasePlayer()
        if(remaining<=0){status="没有可播放的文件";promote();sync();return}
        recommending=radio
        queue=subset ?: songs.filter{it.category==item.category}
        if(selected?.uri!=item.uri || !restore){bookmark=0;length=0}
        selected=item;status="";counted=false
        val p=MediaPlayer()
        player=p;autoPlay=true
        promote()
        fun failed(){
            if(player!==p)return
            releasePlayer()
            val next=queue.getOrNull((queue.indexOfFirst{it.uri==item.uri}+1)%maxOf(1,queue.size))
            val failedVersion=version
            if(next!=null && remaining>1)h.post{ if(version==failedVersion && player==null&&!asleep&&!disposed)play(next,remaining-1,subset=queue,radio=recommending) }
            else {status="播放失败，请检查存储卡";promote();sync()}
        }
        p.setOnErrorListener { _,_,_-> failed();true }
        p.setOnCompletionListener {
            if(player!==p)return@setOnCompletionListener
            save(0);ready=false
            if(repeatOne && !clock.expired(now())){
                play(item,queue.size,false,queue,recommending)
            }else if(item.category==2 && prefs.getBoolean("storyInteraction",false) && !clock.expired(now()) && chat.isEmpty()){
                afterStory(item)
            }
            else if(item.category==2&&queue.lastOrNull()?.uri==item.uri){releasePlayer();promote();sync()}
            else skip(1,manual=false)
        }
        p.setOnPreparedListener {
            if(player!==p)return@setOnPreparedListener
            ready=true
            prefs.edit().putString("last",item.uri).apply()
            length=p.duration.coerceAtLeast(0)
            if(restore){val ms=if(bookmark>0)bookmark else db.position(item);if(ms in 1 until length)p.seekTo(ms)}
            val pending=intro
            if(autoPlay && pending!=null && pending.id==turn){
                pending.prepared=true
                sendReceipt(pending.id,pending.key,"ready")
            }else if(autoPlay)resume() else sync()
            followWhenReady?.let{followAfterReply(it)}
        }
        runCatching{
            p.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
            p.setDataSource(this,Uri.parse(item.uri));p.prepareAsync()
        }.onFailure{failed()}
        refresh?.invoke()
    }
    fun resume(){
        if(cloudStory)return
        if(story!=null){continueStory();return}
        if(asleep||clock.expired(now()))return
        if(player==null){
            val wasCounted=counted
            selected?.let{play(it,remaining=queue.size,restore=true,subset=queue,radio=recommending)}
            counted=wasCounted
            return
        }
        autoPlay=true
        pausedByVoice=false
        if(!ready)return
        if(am.requestAudioFocus(focus,AudioManager.STREAM_MUSIC,AudioManager.AUDIOFOCUS_GAIN)!=AudioManager.AUDIOFOCUS_REQUEST_GRANTED){status="暂时不能播放";releasePlayer();promote();sync();return}
        volume()
        player?.start();playing=true;lastSave=now()
        if(!counted){feedback(false);counted=true}
        promote();sync()
    }
    fun pause(forVoice:Boolean=false){
        if(cloudStory){endChat();return}
        clearIntro()
        if(story!=null){cancelStory();releasePlayer();promote()}
        if(!forVoice){snapshot.discard();version++}
        autoPlay=false
        h.removeCallbacks(restoreVolume)
        musicScale=1f
        if(playing){player?.pause();playing=false;save()}
        sync()
        if(!forVoice && ear==null){releasePlayer();promote()}
    }
    fun toggle(){if(cloudStory || playing||autoPlay)pause() else resume()}
    fun skip(dir:Int,manual:Boolean=true){
        if(cloudStory){endChat();return}
        if(queue.isEmpty())return
        val i=queue.indexOfFirst{it.uri==selected?.uri}
        if(manual&&dir>0&&playing&&position<15_000)feedback(true)
        if(dir>0&&selected?.category==2&&i==queue.lastIndex){pause();return}
        if(dir>0 && i==queue.lastIndex && recommending && playRecommended())return
        play(queue[(i+dir+queue.size)%queue.size],remaining=queue.size,subset=queue,radio=recommending)
    }
    var onVolume:(()->Unit)?=null
    private var musicScale=1f
    private val restoreVolume=object:Runnable{
        override fun run(){
            if(asleep || disposed || chat.isNotEmpty() || !playing)return
            musicScale=minOf(1f,musicScale+.16f)
            volume()
            if(musicScale<1f)h.postDelayed(this,40)
        }
    }
    private val levels by lazy { VolumeController(am,prefs.getInt("cap",device.volumeCap)) }
    val mediaPercent get()=levels.percent
    val volumeAdjustable get()=levels.adjustable
    val volumeLabel get()="音量 $mediaPercent%"
    fun setMediaPercent(value:Int) {
        levels.change("set",value,parent=true)
        onVolume?.invoke()
    }
    private var previewingReply = false
    internal fun previewReply(on: Boolean) {
        if (previewingReply == on) return
        previewingReply = on
        volume()
    }
    private fun voiceGain()=clock.gain(now()) * if (Reminders.signaling || previewingReply) .16f else 1f
    fun volume(delta:Int=0){
        if(delta!=0){
            levels.change(if(delta>0)"up" else "down",show=true)
            onVolume?.invoke()
        }
        val gain=voiceGain()*(if(chat.isNotEmpty()).2f else musicScale)
        if(ready)player?.setVolume(gain,gain)
        voiceOutput.gain(voiceGain())
        story?.volume()
    }
    private fun changeVolume(target:String,change:String,value:Int=-1):String{
        if (target!="media" && target!="voice") return "denied"
        val actual=levels.change(change,value) ?: return "denied"
        onVolume?.invoke()
        volume()
        return "volume:$actual"
    }

    // Must be called from a visible, permission-checked Activity.
    fun microphone(enable:Boolean){
        if(!enable){
            generation++;ear?.close();ear=null;listening=false
            if (!cloudStory || asleep) endChat()
            worker.execute{engine?.close();engine=null};promote();return
        }
        if(ear!=null||asleep||timerMuted||dark && screenMicOnly)return
        val tag=++generation
        val source=Ear(assets,device){name,data,captureId->h.post{
            if(tag!=generation || disposed || asleep || clock.expired(now()) ||
                (captureId!=null && (captureId!=turn || (!capturing && name!="interrupt")))){
                data?.fill(0)
                return@post
            }
            when(name){
                "ready"->{listening=true;refresh?.invoke()}
                "wake"->if(story==null && chat.isEmpty() && !wakeSuppressed){
                    val wasPlaying=playing
                    beginChat(false)
                    val current=turn
                    // Let the local loudspeaker tail decay after the player has paused.
                    h.postDelayed({
                        if(tag==generation && current==turn && chat.isNotEmpty() && !asleep && !disposed)capture(afterWake=true)
                    },if(wasPlaying)160L else 0L)
                } else if(story==null && chat.isEmpty())ear?.reset()
                "interrupt"->if(thinking)interruptChat(true) else if(speaking)ear?.busy()
                "speech"->{clock.speaking(now());schedule();if(foreground)hold()}
                "ack"->acknowledgeWake()
                "wav"->if(chat.isNotEmpty() && data!=null){
                    if(online)submit(data)
                    else { data.fill(0);notice("在线对话未开启，请家长设置") }
                }
                "quiet"->endChat()
                "failed"->{
                    val active=chat.isNotEmpty() && !cloudStory
                    microphone(false);status="录音不可用"
                    if(active)notice(status) else refresh?.invoke()
                }
            }
        }}
        ear=source
        updateWakePolicy()
        runCatching{promote();recorder.execute{source.run()}}.onFailure{
            ear=null;status="无法启动麦克风";promote()
        }
    }
    private val online get()=prefs.getBoolean(VoiceProfile.ONLINE,false)
    private var phase=Phase.STANDBY
    private var lastOp=""
    private var mediaVersion = -1L
    private var openPlayer=false
    private var openHome=false
    internal fun takeHomeRequest():Boolean=openHome.also{openHome=false}
    private var acceptedInstruction=false
    private var pausedByVoice=false
    private var followWhenReady:Long?=null
    internal fun takePlayerRequest():Boolean=openPlayer.also{openPlayer=false}
    val capturing get()=phase==Phase.COMMAND || phase==Phase.FOLLOW
    val following get()=phase==Phase.FOLLOW
    val thinking get()=phase==Phase.PROCESSING
    val speaking get()=phase==Phase.TALK
    private val voiceOutput=VoiceOutput { id ->
        h.post {
            if(id==turn && !disposed && !asleep){
                ear?.busy()
                phase=Phase.TALK
                refresh?.invoke()
            }
        }
    }
    val speechLevel get()=if(speaking)voiceOutput.level() else 0f
    val micLevel get()=if(capturing)ear?.level ?: 0f else 0f

    private var engineBand = ""
    private fun voiceAgent(): Engine {
        val current = VoiceProfile.band(prefs)
        if (engineBand != current) {
            engine?.close()
            engine = null
            engineBand = current
        }
        return engine ?: VoiceProfile.open(this, callback).also { engine = it }
    }
    fun resetVoice(){
        if(chat.isNotEmpty())endChat()
        worker.execute{engine?.close();engine=null}
    }
    val wakeSuppressed get()=Reminders.signaling || inParentPanel || cloudStory || (playing && prefs.getBoolean("buttonDuringPlayback",false))
    val tapToTalkAvailable get()=!Reminders.signaling && online && listening && !asleep && !inParentPanel && !prefs.getBoolean("baby",true)
    val micStarting get()=ear!=null && !listening
    private fun acknowledgeWake(){
        if(!online){notice("我在 · 在线对话未开启");return}
        val id=++turn
        phase=Phase.PROCESSING
        chat="我在听…"
        refresh?.invoke()
        voiceOutput.start(id,voiceGain())
        worker.execute {
            if(turn!=id || !online)return@execute
            runCatching {
                val agent=voiceAgent()
                if(turn==id && online)agent.startWake(id,cacheDir.absolutePath)
            }.onFailure { h.post {if(turn==id && !disposed)finishOutput(id,true)} }
        }
    }
    private fun finishOutput(id:Long, wake:Boolean){
        val delay=runCatching{voiceOutput.finish(id)}.getOrDefault(0L)
        h.postDelayed({
            if(disposed || asleep || id!=turn)return@postDelayed
            voiceOutput.stop()
            releaseIntro(id)
            if(cloudStory || !online || !listening || clock.expired(now()))endChat()
            else if(wake){
                chat="我在听，你想听什么？"
                capture()
            }else followAfterReply(id)
        },delay)
    }
    private fun followAfterReply(id:Long){
        if(id!=turn || disposed || asleep || chat.isEmpty())return
        if(autoPlay && !ready){
            phase=Phase.PROCESSING
            followWhenReady=id
            h.postDelayed({if(followWhenReady==id && id==turn)endChat()},3000)
            return
        }
        followWhenReady=null
        val seconds=ConversationPolicy.waitSeconds(prefs.getInt("followSeconds",8),lastOp)
        if(seconds<=0 || !online || !listening || clock.expired(now())){endChat();return}
        // On the D10 avoid feeding its own song to ASR if hardware AEC could not start.
        if(playing && device.id=="d10" && ear?.echoCancellation==false){
            snapshot.remember(version,true)
            pause(true)
            h.postDelayed({if(id==turn && !asleep && !disposed)capture(follow=true,seconds=seconds)},160)
        }else capture(follow=true,seconds=seconds)
    }
    private fun capture(follow:Boolean=false,afterWake:Boolean=false,seconds:Int=8){
        if (Reminders.signaling) { endChat(); return }
        if(!listening || (!online && !afterWake) || asleep || disposed){endChat();return}
        phase=if(follow)Phase.FOLLOW else Phase.COMMAND
        ear?.listen(turn,follow,afterWake,seconds)
        refresh?.invoke()
    }
    fun interruptChat(keyword:Boolean=false){
        if(cloudStory){endChat();return}
        if(!thinking && !speaking)return
        conversations.cancel()
        val previous=turn++
        if(intro!=null){
            snapshot.remember(version,autoPlay)
            pause(true)
        }
        followWhenReady=null
        voiceOutput.stop()
        worker.execute{engine?.cancel(previous)}
        chat="我在听，你想听什么？"
        capture(afterWake=keyword)
    }
    // A story owns its audio focus and engine. It never starts a microphone or a follow-up turn.
    internal fun tellStory(topic: String) {
        if (disposed || asleep || !visible || inParentPanel || chat.isNotEmpty() || story!=null ||
            !prefs.getBoolean(VoiceProfile.CLOUD,false) || clock.expired(now())) return
        pause()
        releasePlayer()
        if (am.requestAudioFocus(focus,AudioManager.STREAM_MUSIC,AudioManager.AUDIOFOCUS_GAIN)
                != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            notice("现在不能播放，请稍后再试")
            return
        }
        val id=++turn
        acceptedInstruction=false
        openPlayer=false
        openHome=false
        cloudStory=true
        phase=Phase.PROCESSING
        chat="芽芽在想一个关于${topic}的故事…"
        updateWakePolicy()
        voiceOutput.start(id,voiceGain())
        if (runCatching { promote() }.isFailure) {
            endChat()
            return
        }
        refresh?.invoke()
        worker.execute {
            runCatching {
                if(turn!=id)return@execute
                val agent=VoiceProfile.openStory(this,callback)
                narrator=agent
                if(turn==id)agent.startStory(id,topic)
            }.onFailure { h.post { if(id==turn && !disposed)notice("云故事暂时不可用，请家长检查密钥") } }
        }
    }

    fun beginChat(manual:Boolean=true){
        if (Reminders.signaling) return
        if(asleep || inParentPanel)return
        if(cloudStory){endChat();return}
        if(chat.isNotEmpty()){
            if(thinking || speaking)interruptChat() else endChat()
            return
        }
        if((manual && !online) || !listening){
            if(!manual){ear?.reset();return}
            notice(when{
                !online -> "在线对话未开启，请家长设置"
                ear!=null -> "麦克风正在准备，请稍后再试"
                else -> "麦克风未开启，请家长设置"
            })
            return
        }
        ++turn
        lastOp=""
        openHome=false
        openPlayer=false
        acceptedInstruction=false
        pausedByVoice=false
        chat="我在听，你想听什么？"
        snapshot.remember(version,playing || autoPlay)
        pause(true)
        if(manual)capture()
        refresh?.invoke()
    }
    private fun notice(text:String){
        conversations.cancel()
        releaseIntro(turn)
        phase=Phase.NOTICE
        ear?.busy()
        voiceOutput.stop()
        val id=++turn
        worker.execute{engine?.cancel(id-1);narrator?.cancel(id-1)}
        chat=text
        refresh?.invoke()
        h.postDelayed({if(!disposed && id==turn)endChat()},8000)
    }
    private fun submit(wav:ByteArray){
        if(!online || !capturing){wav.fill(0);endChat();return}
        phase=Phase.PROCESSING
        lastOp=""
        val id=++turn
        ear?.interruptible(id)
        voiceOutput.start(id,voiceGain())
        val canPause=playing || autoPlay || snapshot.pending(version)
        mediaVersion=if(canPause) version else -1L
        chat="正在识别…";refresh?.invoke()
        worker.execute {
            runCatching{
                if(id!=turn || !online)return@runCatching
                val agent=voiceAgent()
                if(id!=turn || !online)return@runCatching
                agent.startMediaTurn(id,cacheDir.absolutePath,canPause)
                agent.submitWav(id,wav)
            }.onFailure{h.post{if(id==turn&&!disposed)notice("请家长检查语音设置和密钥")}}
            wav.fill(0)
        }
    }
    // A prepared player waits for the short spoken acknowledgement to drain.
    // The main looper owns both preparation and cancellation.
    private class Intro(val id:Long,val key:String,var prepared:Boolean=false)
    private var intro:Intro?=null
    private fun sendReceipt(id:Long,key:String,result:String){
        worker.execute{runCatching{engine?.submitToolResult(id,key,result)}}
    }
    private fun clearIntro(){
        val pending=intro ?: return
        intro=null
        if(!pending.prepared && pending.id==turn)sendReceipt(pending.id,pending.key,"failed")
    }
    private fun releaseIntro(id:Long){
        if(intro?.id!=id)return
        intro=null
        if(autoPlay && ready && !asleep && !disposed)resume()
    }
    private fun replyToPlayer(id:Long,key:String,result:String){
        chat=when {
            result=="stale" -> "播放已变化"
            lastOp=="pause" && result=="stopped" -> "已暂停"
            else -> receipt(result)
        }
        if(lastOp=="play_category" || lastOp=="play_match" || lastOp=="recommend"){
            val state=if(result.startsWith("{"))JSONObject(result).optString("status") else result
            if(state=="pending" && autoPlay){
                val pending=Intro(id,key)
                intro=pending
                // Go waits at most three seconds for a receipt. Slow files still play.
                h.postDelayed({
                    if(intro===pending && id==turn && !pending.prepared){
                        intro=null
                        sendReceipt(id,key,"pending")
                    }
                },2200)
                return
            }
            sendReceipt(id,key,if(state=="pending" || state=="stopped")"failed" else result)
            return
        }
        sendReceipt(id,key,result)
        if(result.startsWith("volume:") && snapshot.restore(version))resume()
    }
    private fun receipt(result:String):String {
        if(result.startsWith("volume:"))return "音量 "+result.substringAfter(":")+"%"
        if(result=="denied")return "暂时无法调节"
        if(result.startsWith("{")){
            val r=JSONObject(result)
            return when(r.optString("status")){
                "empty"->"曲库里还没有找到"
                "ambiguous"->"有多个匹配，请指定歌手或专辑"
                "matches"->"找到 "+r.optInt("count")+" 首："+(r.optJSONArray("items")?.optString(0) ?: "")
                else->"正在打开本地音频"
            }
        }
        return when(result){"empty"->"曲库里还没有找到";"pending"->"正在打开本地音频";"playing"->"正在播放";else->"已停止"}
    }
    private val callback=object:Callback, PlaybackGate {
        override fun awaitPlayback(id: Long): Boolean =
            id == turn && runCatching { voiceOutput.awaitPlayback(id) }.getOrDefault(false) && id == turn

        override fun onPCM(id:Long,pcm:ByteArray) {
            if(id!=turn)return
            runCatching { voiceOutput.write(id,pcm) }.onFailure {
                h.post { if(!disposed && id==turn)notice("暂时无法播放语音") }
            }
        }
        override fun onEvent(value:String){
            val obj=JSONObject(value)
            val id=obj.getLong("turn_id")
            // Go sends this event before its first PCM callback. Set pitch before opening AudioTrack.
            if (id == turn && obj.optString("type") in listOf("brief","wake_reply") &&
                obj.optString("payload").endsWith("！") && prefs.getBoolean(VoiceProfile.CHEERFUL,true)) {
                voiceOutput.brighten(id)
            }
            h.post{
                if(disposed || asleep || turn!=id || clock.expired(now()) || completedTurn==id)return@post
                val type=obj.getString("type")
                if(type=="wake_done" || type=="done")completedTurn=id
                if (cloudStory && type !in setOf("story_line","done","error")) return@post
                when(type){
                    "story_line" -> if(cloudStory)chat=obj.getString("payload")
                    "final"->{
                        conversations.begin(id,obj.optString("payload"))
                        acceptedInstruction=true
                        clock.validSpeech(now());schedule();if(foreground)hold()
                        chat="回答中…"
                    }
                    "empty"->chat="没听清，请再说一次"
                    "brief","wake_reply"->chat=obj.getString("payload")
                    "text"->chat=(if(chat=="回答中…")"" else chat)+obj.getString("payload")
                    "error"->notice(if(cloudStory)"故事停下了，请家长检查网络和密钥" else if(obj.optString("payload")=="timeout")"连接超时，请再试一次"
                        else "语音服务不可用，请检查网络和密钥")
                    "wake_done"->finishOutput(id,true)
                    "done"->{
                        if(!cloudStory && chat!="回答中…")conversations.finish(id,chat) else conversations.cancel()
                        finishOutput(id,false)
                    }
                    "command"->{
                        val data=obj.getJSONObject("payload")
                        val key=data.getString("command_id")
                        if(acknowledged==key)return@post
                        acknowledged=key
                        lastOp=data.optString("op")
                        if (lastOp == "cloud_story") {
                            val topic = data.optString("note")
                            if (visible && !inParentPanel && prefs.getBoolean(VoiceProfile.CLOUD,false) &&
                                topic in listOf("月亮","森林","大海")) {
                                endChat()
                                tellStory(topic)
                            } else sendReceipt(id,key,"请在桌面开启云故事。")
                            return@post
                        }
                        if (lastOp.startsWith("reminder_") || lastOp == "time_now" || lastOp == "date_now") {
                            Reminders.command(applicationContext, data, { turn == id }) { reply ->
                                if (turn == id && !disposed) sendReceipt(id,key,reply)
                            }
                            return@post
                        }
                        val result=if(lastOp=="pause" && mediaVersion!=version)"stale" else control(data)
                        if(id!=turn)return@post
                        replyToPlayer(id,key,result)
                    }
                }
                refresh?.invoke()
            }
        }
    }
    private fun control(p:JSONObject):String{
        when(p.getString("op")){
            "search_library","play_match"->return selectMusic(songs,p){hits->
                play(hits.first(),hits.size,subset=hits)
            }
            "recommend"->if(!playRecommended())return "empty"
            "next"->if(queue.isEmpty())return "empty" else skip(1)
            "prev"->if(queue.isEmpty())return "empty" else skip(-1)
            "resume"->resume()
            "pause"->{pause();pausedByVoice=true}
            "repeat"->selected?.let{play(it,queue.size,restore=false,subset=queue,radio=recommending)}
            "quieter"->return changeVolume("media","down")
            "louder"->return changeVolume("media","up")
            "volume"->return changeVolume(p.optString("target"),p.optString("change"),p.optInt("percent",-1))
            "play_category"->{
                val cat=listOf("kids","music","story").indexOf(p.optString("category"))
                val song=songs.firstOrNull{it.category==cat} ?: return "empty"
                play(song)
            }
            "sleep"->sleep()
            else ->return "denied"
        }
        return if(playing)"playing" else if(autoPlay)"pending" else "stopped"
    }
    fun endChat(){
        conversations.cancel()
        val previous=turn++
        releaseIntro(previous)
        followWhenReady=null
        if(acceptedInstruction && chat.isNotEmpty() && !asleep){
            openHome=pausedByVoice && !playing && !autoPlay
            openPlayer=playing || autoPlay
        }
        if (cloudStory) {
            cloudStory=false
            am.abandonAudioFocus(focus)
            updateWakePolicy()
            worker.execute { narrator?.close();narrator=null }
            promote()
        }
        val wasChat=chat.isNotEmpty()
        phase=Phase.STANDBY
        voiceOutput.stop()
        chat="";ear?.reset()
        clock.finishSpeech()
        if(playing && wasChat){
            musicScale=.2f
            h.removeCallbacks(restoreVolume)
            h.post(restoreVolume)
        }
        schedule()
        worker.execute{engine?.cancel(previous)}
        if(snapshot.restore(version) && !asleep){
            if(wasChat && acceptedInstruction)openPlayer=true
            resume()
        }
        refresh?.invoke()
    }
    fun sleep(){
        if(asleep)return
        asleep=true;counted=false;openPlayer=false;openHome=false
        clock.timer(now(),0)
        scanEpoch++
        pendingScan?.let{h.removeCallbacks(it)}
        pendingScan=null
        if(status=="正在扫描…")status="扫描暂停，请重扫"
        cancelStory()
        h.removeCallbacks(tick)
        snapshot.discard()
        save();releasePlayer()
        microphone(false)
        refresh?.invoke()
    }
    override fun onDestroy(){
        Reminders.listener = null
        unregisterReceiver(screen)
        disposed=true;refresh=null
        sleep();media.release()
        h.removeCallbacksAndMessages(null)
        io.execute{conversations.close();db.close()};io.shutdown();recorder.shutdown();worker.shutdown()
        super.onDestroy()
    }
}
