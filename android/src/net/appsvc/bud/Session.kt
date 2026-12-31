@file:Suppress("DEPRECATION")
package net.appsvc.bud

import net.appsvc.bud.reminders.Reminders
import net.appsvc.bud.access.*
import android.net.wifi.WifiManager
import net.appsvc.bud.learning.LearningPrefs
import net.appsvc.bud.learning.LearningRun

import net.appsvc.bud.catalog.CatalogTags
import net.appsvc.bud.catalog.Library
import net.appsvc.bud.catalog.Listening
import net.appsvc.bud.catalog.Song
import net.appsvc.bud.catalog.completeMetadata
import net.appsvc.bud.catalog.recommend
import net.appsvc.bud.voice.DeviceCommands
import net.appsvc.bud.voice.VoiceAgent
import net.appsvc.bud.device.DeviceProfile
import net.appsvc.bud.playback.Clock
import net.appsvc.bud.playback.Snapshot
import net.appsvc.bud.playback.StoryInteraction
import net.appsvc.bud.playback.VolumeController
import net.appsvc.bud.voice.ConversationPolicy
import net.appsvc.bud.voice.Phase
import net.appsvc.bud.voice.Ear
import net.appsvc.bud.voice.KwsTrial
import net.appsvc.bud.voice.ActiveTime
import net.appsvc.bud.voice.PlayStart
import net.appsvc.bud.voice.UsageLog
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
import org.json.JSONObject

/** Main looper serializes playback, timers and command receipts. Bindings only expose local UI state. */
class Session: Service() {
    inner class Local: Binder() { val session get() = this@Session }
    private val h=Handler(Looper.getMainLooper())
    private val io=Executors.newSingleThreadExecutor()
    private val recorder=Executors.newSingleThreadExecutor()
    internal val conversations by lazy { net.appsvc.bud.parent.ConversationHistory(this,io,h) }
    private val db by lazy { Library(this) }
    val prefs by lazy { getSharedPreferences("bud",0) }
    internal var restricted = false
        private set
    internal var access = MediaAccess()
        private set
    internal fun shelf(category: Int) = access.shelf(category)
    internal val childSkills get() = LearningPrefs.enabled(prefs).filterTo(linkedSetOf<String>(),access::childSkill)
    internal val canLearn get() = access.lessons && childSkills.isNotEmpty()
    internal val firstShelf get() = (0..2).firstOrNull(::shelf)
    @Volatile internal var allSongs = listOf<Song>()
        private set

    private fun filterLibrary(items: List<Song>) {
        allSongs = items
        songs = items.filter { it.category in 0..2 && access.allows(it.category) }
    }

    internal fun mediaChanged() {
        val before = access
        access = prefs.mediaAccess()
        if (before.cloud != access.cloud) resetVoice()
        filterLibrary(allSongs)
        queue = queue.filter { access.allows(it.category) }
        if (learning != null && (!canLearn || before.kids != access.kids ||
            learning?.familyCard?.skill?.let { it !in childSkills } == true)) endChat()
        if (selected?.let { !access.allows(it.category) } == true) {
            snapshot.discard()
            version++
            cancelStory()
            save()
            releasePlayer()
            selected = null
            bookmark = 0
            length = 0
            playStart = PlayStart()
            recommending = false
            promote()
        }
        if (selected == null) {
            selected = queue.firstOrNull() ?: songs.firstOrNull()
            if (queue.isEmpty()) queue = songs.filter { it.category == selected?.category }
        }
        sync()
    }

    private val boundary = Runnable { AccessSchedule.reconcile(this) }
    private val wifiReceiver = AccessReceiver()
    private fun applyWindow(blocked: Boolean, at: Long?) {
        h.removeCallbacks(boundary)
        if (at != null) h.postDelayed(boundary, (at - System.currentTimeMillis()).coerceAtLeast(1))
        if (restricted == blocked) return
        restricted = blocked
        if (blocked) {
            if (!asleep) sleep() else refresh?.invoke()
        } else {
            if (visible) {
                touch()
                syncMic()
            }
            refresh?.invoke()
        }
    }

    private val am by lazy { getSystemService(AudioManager::class.java) }
    private val lock by lazy { getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"bud:session").apply { setReferenceCounted(false) } }
    private val media by lazy { MediaSession(this,"BudOS") }
    private val snapshot=Snapshot()
    private var clock=Clock(now())
    internal val device by lazy { DeviceProfile(assets) }
    val screenMicOnly get()=prefs.getBoolean("screenMicOnly",device.screenMicOnly)
    val autoSleep get() = !prefs.contains("idleMinutes")
    val idleMinutes get() = sleepMinutes(
        if (autoSleep) null else prefs.getInt("idleMinutes", 15),
        playing || autoPlay || story != null || cloudStory || learning != null || snapshot.pending(version)
    )
    val sleepLabel get() = if (autoSleep) "待机 5 分钟 · 播放 15 分钟" else "空闲 $idleMinutes 分钟"
    fun restoreAutoSleep() {
        prefs.edit().remove("idleMinutes").apply()
        applyPowerPolicy()
    }
    fun setIdleMinutes(value:Int){
        require(value in 1..120)
        prefs.edit().putInt("idleMinutes",value).apply()
        applyPowerPolicy()
    }

    internal val metrics by lazy { BudMetrics(this) }
    private var countedReply = Long.MIN_VALUE
    private val activeTime = ActiveTime()
    private val checkpointTime = Runnable { updateTime(true) }
    private fun updateTime(checkpoint: Boolean = false) {
        h.removeCallbacks(checkpointTime)
        if (disposed || asleep || restricted || inParentPanel || !visible || dark) activeTime.stopBrowsing()
        val ongoing = !disposed && !asleep && !restricted && (playing || story != null || chat.isNotEmpty())
        val delay = activeTime.update(now(), System.currentTimeMillis(), ongoing, checkpoint) { at, ms ->
            UsageLog.get(this).activeTime(at, ms)
            metrics.count("minutes", ms)
        }
        if (delay > 0) h.postDelayed(checkpointTime, delay)
    }
    internal fun childInput() {
        if (visible && !dark && !restricted && !asleep && !inParentPanel) {
            metrics.interact()
            activeTime.browse(now())
            updateTime()
        }
    }
    internal fun readActivity(day: String, callback: (net.appsvc.bud.voice.ActivityDay?) -> Unit) {
        updateTime(true)
        UsageLog.get(this).activity(day, callback)
    }

    private var visible=false
    private var dark=false
    internal val canShowCard get()=visible && !dark && !asleep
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
        updateTime()
        if ((!visible || dark) && learning?.visualOnly == true) endChat()
        if(foreground && clock.expired(now()) && !asleep)sleep()
        syncMic()
    }
    private fun syncMic(){
        val allowed=prefs.getBoolean("mic",false) && !timerMuted && !(dark && screenMicOnly) &&
            checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)==android.content.pm.PackageManager.PERMISSION_GRANTED
        if(!allowed && ear!=null)microphone(false)
        else if(allowed && visible && !asleep && ear==null)microphone(true)
    }
    private var configuredMinutes = 0
    private var chargingStandby = false
    private fun updateCharging(){
        val plugged=prefs.getBoolean("stayCharging",false) && getSystemService(BatteryManager::class.java).isCharging
        chargingStandby = plugged
        configuredMinutes = idleMinutes
        clock.configure(now(), configuredMinutes, plugged)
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
    var cloudStory=false
        private set
    internal var learning: LearningRun? = null
        private set
    private var ear: Ear?=null
    @Volatile private var turn=0L
    private var version=0L
    private var player:MediaPlayer?=null
    var story:StoryInteraction?=null
        private set(value) { field = value; updateTime() }
    private var foreground=false
    private var ready=false
    private var autoPlay=false
    private var lastSave=0L
    @Volatile private var disposed=false
    @Volatile private var scanEpoch=0L
    private val screen=object:BroadcastReceiver(){
        override fun onReceive(context:Context,intent:Intent) {
            if(intent.action==Intent.ACTION_SCREEN_OFF){
                dark=true
                updateTime()
                if (learning?.visualOnly == true) endChat()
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
    private var playStart=PlayStart()
    private var recommending=false
    private val focus=AudioManager.OnAudioFocusChangeListener { if(it<0) h.post { if(!disposed) pause() } }
    var refresh:(()->Unit)?=null
    internal var onHomeRequest:(()->Unit)?=null
    internal var onVoiceWake:(()->Unit)?=null
    @Volatile var songs=listOf<Song>();private set
    var selected:Song?=null;private set
    internal val loadingTrack get() = player != null && autoPlay && !ready
    internal val canPauseTrack get() = playing || loadingTrack
    var playing=false
        private set(value) {
            if (field != value) { field = value; updateTime() }
        }
    var asleep=false;private set
    var status="";private set
    var chat=""
        private set(value) {
            val changed = field.isEmpty() != value.isEmpty()
            field = value
            if (changed) updateTime()
        }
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
        io.execute { runCatching { db.save(item,saved) } }
    }
    override fun onBind(intent:Intent)=Local()
    override fun onStartCommand(intent:Intent?,flags:Int,id:Int)=START_NOT_STICKY
    override fun onCreate(){
        super.onCreate()
        VoiceProfile.migrate(prefs)
        if (device.id == "d10") {
            clearKwsTrials()
        }
        metrics.start()
        conversations.startCleanup()
        Reminders.listener = { active ->
            if (active && (capturing || learning!=null)) endChat()
            updateWakePolicy()
            volume()
            refresh?.invoke()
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
        access = prefs.mediaAccess()
        registerReceiver(wifiReceiver, IntentFilter(WifiManager.WIFI_STATE_CHANGED_ACTION))
        AccessSchedule.listener = ::applyWindow
        AccessSchedule.activate(this)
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
            if((playing || story!=null || cloudStory || learning!=null) && clock.deadline-n<=3000)volume()
            schedule()
        }
    }
    private fun saveInterval()=if(selected?.category==2)device.storySaveMs else device.musicSaveMs
    private fun schedule(){
        h.removeCallbacks(tick)
        if(asleep || disposed)return
        // Reconfigure only on an actual change of duration. Track progression
        // and auto-advance must not extend the playback deadline.
        val minutes = idleMinutes
        if (minutes != configuredMinutes) {
            configuredMinutes = minutes
            clock.configure(now(), minutes, chargingStandby)
            if (foreground) hold()
        }
        val write=if(playing)lastSave+saveInterval() else null
        val n=now()
        val wait=clock.nextDelay(n,playing||story!=null||cloudStory||learning!=null,write)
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
                val allowed = prefs.mediaAccess()
                val initial=items.find{it.uri==last && allowed.allows(it.category)} ?: items.firstOrNull{allowed.allows(it.category)}
                Triple(items, db.history().toMutableMap(), initial?.let{it to db.position(it)})
            }
            h.post {
                if(disposed)return@post
                if(!current())return@post
                if(list.isSuccess){
                    val (items,stats,initial)=list.getOrThrow()
                    filterLibrary(items)
                    history=stats
                    if(root!=null && selected!=null) {
                        val replacement=songs.find{it.uri==selected?.uri}
                        if(replacement==null){pause();releasePlayer();bookmark=0;length=0;snapshot.discard();playStart=PlayStart();promote()}
                        selected=replacement
                    }
                    if(selected==null && initial!=null && access.allows(initial.first.category)){
                        selected=initial.first
                        bookmark=initial.second
                    }
                    if(selected==null) selected=songs.firstOrNull()
                    val byUri=songs.associateBy{it.uri}
                    queue=queue.mapNotNull{byUri[it.uri]}
                    if(queue.isEmpty() || queue.none{it.uri==selected?.uri}){
                        recommending=false
                        queue=songs.filter { it.category==selected?.category }
                    }
                    status=if(root==null) "" else "已扫描 "+items.count{cat==-1||it.category==cat}+" 项"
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
                    filterLibrary(updated)
                    songs.find{it.uri==song.uri}?.let{replacement->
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
        if(restricted)return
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
        if(ear==null&&player==null&&story==null&&!cloudStory&&learning==null){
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
            .setContentText(if(learning!=null)"芽芽正在陪我学" else if(cloudStory)"芽芽正在讲故事" else if(ear!=null)"本地唤醒已开启" else "本地播放器")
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
        io.execute { runCatching { db.save(item,ms) } }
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
        updateTime(true)
        updateWakePolicy()
        if (visible && chat.isNotEmpty()) endChat()
    }
    internal var kwsTrials: List<KwsTrial> = emptyList()
        private set
    internal fun clearKwsTrials() {
        if (device.id != "d10") return
        kwsTrials = listOf(KwsTrial(false), KwsTrial(true))
        updateWakePolicy()
    }
    private fun updateWakePolicy(){
        val source = ear ?: return
        val suppressed = wakeSuppressed
        source.suppressWake = suppressed
        if (device.id != "d10") return
        val playback = playing || story != null || cloudStory || learning != null || Reminders.signaling
        source.standbyTrial = if (KwsTrial.eligible(device.id, suppressed, playback, phase == Phase.STANDBY)) {
            kwsTrials.getOrNull(if (prefs.getBoolean(KwsTrial.KEY, false)) 1 else 0)
        } else null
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
        if(asleep || restricted || !access.allows(item.category) || clock.expired(now()))return
        if(cloudStory || learning!=null)endChat()
        discardInterrupted()
        cancelStory()
        version++;snapshot.discard()
        val switching = selected != null
        save();releasePlayer()
        if(remaining<=0){status="没有可播放的文件";promote();sync();return}
        recommending=radio
        queue=subset?.filter { access.allows(it.category) } ?: songs.filter{it.category==item.category}
        if(selected?.uri!=item.uri || !restore){bookmark=0;length=0}
        selected=item;status="";playStart=PlayStart()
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
        fun prepared(position: Int) {
            if (disposed || asleep || player !== p) return
            ready=true
            prefs.edit().putString("last",item.uri).apply()
            length=p.duration.coerceAtLeast(0)
            if (restore && position in 1 until length) p.seekTo(position)
            val pending=intro
            if(autoPlay && pending!=null && pending.id==turn){
                pending.prepared=true
                sendReceipt(pending.id,pending.key,"ready")
            }else if(autoPlay)resume() else sync()
            followWhenReady?.let{followAfterReply(it)}
        }
        p.setOnPreparedListener {
            if (player !== p) return@setOnPreparedListener
            if (!restore || bookmark > 0) prepared(bookmark)
            else io.execute {
                val position = runCatching { db.position(item) }.getOrDefault(0)
                h.post { prepared(position) }
            }
        }
        runCatching{
            p.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
            p.setDataSource(this,Uri.parse(item.uri));p.prepareAsync()
        }.onFailure{failed()}
        // Fast track changes render once via sync(). Only show loading for slow storage.
        if (!switching) refresh?.invoke()
        else h.postDelayed({
            if (!disposed && player === p && loadingTrack) refresh?.invoke()
        }, 150L)
    }
    fun resume(){
        if(restricted || selected?.let { !access.allows(it.category) } == true)return
        if(cloudStory || learning!=null)return
        if(story!=null){continueStory();return}
        if(asleep||clock.expired(now()))return
        if(player==null){
            val previousStart=playStart
            selected?.let{play(it,remaining=queue.size,restore=true,subset=queue,radio=recommending)}
            playStart=previousStart
            return
        }
        autoPlay=true
        if(!ready)return
        if(am.requestAudioFocus(focus,AudioManager.STREAM_MUSIC,AudioManager.AUDIOFOCUS_GAIN)!=AudioManager.AUDIOFOCUS_REQUEST_GRANTED){status="暂时不能播放";releasePlayer();promote();sync();return}
        volume()
        player?.start();playing=true;lastSave=now()
        if(playStart.firstStart()){
            selected?.let { UsageLog.get(this).started(it.category, it.uri); metrics.track(it.category) }
            feedback(false)
        }
        promote();sync()
    }
    fun pause(forVoice:Boolean=false){
        if(cloudStory || learning!=null){endChat();return}
        clearIntro()
        if(story!=null){cancelStory();releasePlayer();promote()}
        if(!forVoice){discardInterrupted();snapshot.discard();version++}
        autoPlay=false
        h.removeCallbacks(restoreVolume)
        musicScale=1f
        if(playing){player?.pause();playing=false;save()}
        sync()
        if(!forVoice && ear==null){releasePlayer();promote()}
    }
    fun toggle(){if(cloudStory || learning!=null || playing||autoPlay)pause() else resume()}
    fun skip(dir:Int,manual:Boolean=true){
        learning?.let { it.advance(replay = dir<0); return }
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
        if(cloudStory)narrationOutput.gain(voiceGain())
        story?.volume()
        learning?.volume()
    }
    internal fun changeVolume(target:String,change:String,value:Int=-1):String{
        if (target!="media" && target!="voice") return "denied"
        val actual=levels.change(change,value) ?: return "denied"
        onVolume?.invoke()
        volume()
        return "volume:$actual"
    }

    // A hit preempts queued text, tools and completion messages. Only the
    // recorder posts these events, once per hit, until the UI changes its mode.
    private fun postMic(name: String, action: Runnable) {
        if (name=="interrupt" || name=="wake") h.postAtFrontOfQueue(action)
        else h.post(action)
    }

    // Must be called from a visible, permission-checked Activity.
    fun microphone(enable:Boolean){
        if(!enable){
            generation++;ear?.close();ear=null;listening=false
            if (asleep || (!cloudStory && learning==null)) endChat()
            callback.resetChat();promote();return
        }
        if(ear!=null||asleep||timerMuted||dark && screenMicOnly)return
        val tag=++generation
        val source=Ear(device){name,data,captureId->postMic(name){
            if(tag!=generation || disposed || asleep || clock.expired(now()) ||
                (captureId!=null && (captureId!=turn || (!capturing && name!="interrupt")))){
                data?.fill(0)
                return@postMic
            }
            when(name){
                "ready"->{
                    listening=true
                    if (thinking || speaking || phase==Phase.NOTICE) ear?.interruptible(turn)
                    refresh?.invoke()
                }
                "wake"->if(chat.isEmpty() && !wakeSuppressed){
                    val wasPlaying=playing || story!=null || Reminders.signaling
                    Reminders.dismissPlayback()
                    if (wasPlaying && !online) {
                        pause()
                        ear?.reset()
                        return@postMic
                    }
                    run { metrics.wake(); onVoiceWake?.invoke() }
                    beginChat(false)
                    val current=turn
                    // Let the local loudspeaker tail decay after the player has paused.
                    h.postDelayed({
                        if(tag==generation && current==turn && chat.isNotEmpty() && !asleep && !disposed)capture(afterWake=true)
                    },if(wasPlaying)160L else 0L)
                } else if(chat.isEmpty())ear?.reset()
                "interrupt"->if(captureId!=null) onInterruptKeyword(captureId)
                "speech"->{clock.speaking(now());schedule();if(foreground)hold()}
                "ack"->acknowledgeWake()
                "wav"->if(chat.isNotEmpty() && data!=null){
                    if(online && learning==null)submit(data)
                    else { data.fill(0);notice("在线对话未开启，请家长设置") }
                }
                "quiet"->endChat()
                "failed"->{
                    val active=chat.isNotEmpty() && !cloudStory && learning==null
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
    private var mediaVersion = -1L
    private var openPlayer=false
    private var requestedPlayback=false
    private var followWhenReady:Long?=null
    private var wakeInputId = -1L
    internal fun takePlayerRequest():Boolean=openPlayer.also{openPlayer=false}
    val capturing get()=phase==Phase.COMMAND || phase==Phase.FOLLOW
    val following get()=phase==Phase.FOLLOW
    val thinking get()=phase==Phase.PROCESSING
    val handingOff get()=phase==Phase.HANDOFF
    val speaking get()=phase==Phase.TALK
    private val voiceOutput=VoiceOutput { id ->
        h.post {
            if(id==turn && !disposed && !asleep){
                // Keep the existing keyword stream across the first PCM callback.
                // Re-arming here would discard a keyword that began while thinking.
                phase=Phase.TALK
                updateWakePolicy()
                refresh?.invoke()
            }
        }
    }
    val speechLevel get()=if(!speaking)0f else if(cloudStory)narrationOutput.level() else voiceOutput.level()
    val micLevel get()=if(capturing)ear?.level ?: 0f else 0f

    internal fun isCurrentTurn(id: Long) = !disposed && turn == id
    private val commands = DeviceCommands(this)
    private val callback = VoiceAgent(this, voiceOutput, ::isCurrentTurn, ::onVoiceEvent, ::notice)

    fun resetVoice(){
        if(chat.isNotEmpty())endChat()
        callback.resetChat()
    }
    val buttonOnly get()=device.id=="d10" && !prefs.getBoolean("keywordWake",false)
    val voiceMode get()=when {
        !prefs.getBoolean("mic",false) -> "关闭语音"
        buttonOnly -> "按键唤醒"
        else -> "语音唤醒"
    }
    val wakeSuppressed get()=buttonOnly || inParentPanel || timerMuted || Reminders.signaling
    val canInterrupt get()=listening && !asleep && !inParentPanel && !timerMuted &&
        ((thinking || speaking) && (online || cloudStory) || learning!=null)
    val keywordInterrupt get()=canInterrupt && !wakeSuppressed
    val canContinueAfterInterrupt get()=online && canInterrupt
    val tapToTalkAvailable get()=!Reminders.signaling && online && listening && !asleep && !inParentPanel && !prefs.getBoolean("baby",true)
    val micStarting get()=ear!=null && !listening
    private fun acknowledgeWake(){
        if(!online){notice("我在 · 在线对话未开启");return}
        val id=++turn
        phase=Phase.PROCESSING
        chat="我在听…"
        refresh?.invoke()
        voiceOutput.start(id,voiceGain())
        ear?.interruptible(id)
        updateWakePolicy()
        callback.wake(id)
    }
    private fun finishOutput(id:Long, wake:Boolean){
        if(cloudStory) storyFinishing=true
        val drain=runCatching{if(cloudStory)narrationOutput.finish(storyTurn) else voiceOutput.finish(id)}.getOrDefault(0L)
        // Keep reading and discarding the loudspeaker tail before arming VAD.
        val delay = if (wake && drain > 0) drain + 120L else drain
        h.postDelayed({
            if(disposed || asleep || id!=turn)return@postDelayed
            voiceOutput.stop()
            releaseIntro(id)
            if(cloudStory || !online || !listening || clock.expired(now()))endChat()
            else if(wake){
                chat="我在听，你想听什么？"
                capture(afterReply=true)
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
        val seconds=ConversationPolicy.waitSeconds(prefs.getInt("followSeconds",8),commands.lastOp)
        if(seconds<=0 || !online || !listening || clock.expired(now())){endChat();return}
        // On the D10 avoid feeding its own song to ASR if hardware AEC could not start.
        if(playing && device.id=="d10" && ear?.echoCancellation==false){
            snapshot.remember(version,true)
            pause(true)
            h.postDelayed({if(id==turn && !asleep && !disposed)capture(follow=true,seconds=seconds)},160)
        }else capture(follow=true,seconds=seconds)
    }
    private fun capture(follow:Boolean=false,afterWake:Boolean=false,seconds:Int=8,afterReply:Boolean=false){
        if (Reminders.signaling) { endChat(); return }
        if(!listening || (!online && !afterWake) || asleep || disposed){endChat();return}
        wakeInputId = if (afterWake || afterReply) turn else -1L
        phase=if(follow)Phase.FOLLOW else Phase.COMMAND
        updateWakePolicy()
        ear?.listen(turn,follow,afterWake,seconds,afterReply)
        refresh?.invoke()
    }
    internal fun onInterruptKeyword(id: Long) {
        if (!isCurrentTurn(id) || clock.expired(now())) return
        if (phase==Phase.NOTICE && !wakeSuppressed) {
            run { metrics.wake(); onVoiceWake?.invoke() }
            Reminders.dismissPlayback()
            if (online) {
                ++turn
                if (cloudStory) stopNarration()
                chat="我在听，你想听什么？"
                capture(afterWake=true)
            } else endChat()
        } else if (keywordInterrupt) interruptChat(keyword = true)
        else if (thinking || speaking || phase==Phase.NOTICE) ear?.interruptible(id)
    }

    private var pausedLesson:LearningRun?=null
    private var pausedStory:String?=null
    private var storyFinishing=false
    private var pendingStoryEvent:Pair<String,JSONObject>?=null
    @Volatile private var storyTurn=-1L
    internal val interruptedContent get()=pausedLesson!=null || pausedStory!=null
    // A story may be waiting for its next audio segment while chat owns the mic.
    // Keep its output and callback identity independent from command turn IDs.
    private val narrationOutput=VoiceOutput { id ->
        h.post {
            if(id==storyTurn && cloudStory && !disposed && !asleep){
                phase=Phase.TALK
                updateWakePolicy()
                refresh?.invoke()
            }
        }
    }
    private val narration:VoiceAgent=VoiceAgent(this,narrationOutput,
        { id -> id==storyTurn && id>=0 && !disposed },
        { _,type,event ->
            if(cloudStory) onVoiceEvent(turn,type,event)
            else if(pausedStory!=null && type=="story_line") pausedStory=event.optString("payload")
            else if(pausedStory!=null && (type=="done" || type=="error")) pendingStoryEvent=type to event
        },{ if(cloudStory) notice(it) else discardInterrupted() })

    internal fun discardInterrupted() {
        pausedLesson?.let {
            pausedLesson=null
            it.close()
            am.abandonAudioFocus(focus)
        }
        if(pausedStory!=null) stopNarration()
    }
    private fun resumeInterrupted():Boolean {
        if(!interruptedContent) return false
        if(!visible || asleep || disposed || restricted || inParentPanel || clock.expired(now()) ||
            playing || autoPlay || Reminders.signaling) {
            discardInterrupted()
            return false
        }
        val run=pausedLesson
        if(run!=null){
            if(!canLearn || run.remaining<=0){ discardInterrupted();return false }
            pausedLesson=null
            learning=run
            chat="陪我学"
            run.resumeStep()
        } else {
            if(!access.cloud){ discardInterrupted();return false }
            chat=pausedStory ?: return false
            pausedStory=null
            cloudStory=true
            phase=Phase.TALK
            ear?.interruptible(turn)
            narrationOutput.resumeStream()
            val pending=pendingStoryEvent
            pendingStoryEvent=null
            if(pending!=null) onVoiceEvent(turn,pending.first,pending.second)
        }
        updateWakePolicy()
        schedule()
        refresh?.invoke()
        return true
    }
    private fun stopNarration() {
        storyTurn=-1L
        storyFinishing=false
        pendingStoryEvent=null
        pausedStory=null
        narrationOutput.stop()
        cloudStory=false
        am.abandonAudioFocus(focus)
        narration.closeStory()
        promote()
    }

    fun interruptChat(keyword: Boolean = false) {
        if (!canInterrupt || (keyword && wakeSuppressed) || clock.expired(now())) return
        Reminders.dismissPlayback()
        // Story permission alone never permits uploading a spoken command.
        if (!online) { endChat(); return }
        if(keyword) run { metrics.wake(); onVoiceWake?.invoke() }
        val guard = keyword && (speaking || playing || learning?.singing==true)
        val previous=turn++
        val next=turn
        phase=Phase.HANDOFF
        followWhenReady=null
        conversations.cancel()
        voiceOutput.stop()
        callback.cancel(previous)
        if (cloudStory && (storyFinishing || storyTurn<0L)) stopNarration()
        else if (cloudStory) {
            pausedStory=chat
            cloudStory=false
            narrationOutput.pauseStream()
        }
        learning?.let {
            if(it.pauseStep()){
                pausedLesson=it
                learning=null
            } else stopLearning()
        }
        if (intro!=null || playing || autoPlay) {
            snapshot.remember(version,playing || autoPlay)
            pause(true)
        }
        updateWakePolicy()
        chat="我在听，你想听什么？"
        if (!guard) {
            capture(afterWake=keyword)
            return
        }
        // Ear keeps a short local tail during speaker decay for joined commands.
        // Do not run VAD on the loudspeaker tail or restart after cancellation.
        refresh?.invoke()
        h.postDelayed({
            if (!isCurrentTurn(next) || phase != Phase.HANDOFF) return@postDelayed
            if (!online || inParentPanel || clock.expired(now())) endChat()
            else capture(afterWake=true)
        },180)
    }
    internal fun startLearning(skill: String = ""): Boolean {
        if (!access.lessons || restricted || disposed || asleep || !visible || inParentPanel || clock.expired(now()) ||
            learning!=null || Reminders.signaling) return false
        val allowed = childSkills
        if (allowed.isEmpty() || skill.isNotEmpty() && skill !in allowed) return false
        snapshot.discard()
        discardInterrupted()
        if (chat.isNotEmpty()) endChat()
        pause()
        releasePlayer()
        val audio = LearningPrefs.audio(prefs) ||
            ((skill.isEmpty() || skill=="nursery") && "nursery" in allowed && songs.any { it.category==0 })
        if (audio && am.requestAudioFocus(focus,AudioManager.STREAM_MUSIC,AudioManager.AUDIOFOCUS_GAIN)
                != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            status="正在使用其他音频，稍后再试"
            return false
        }
        requestedPlayback=false
        openPlayer=false
        chat="陪我学"
        val run=LearningRun(this,callback,voiceOutput,::learningStep,::voiceGain)
        learning=run
        if (audio && runCatching { promote() }.isFailure) {
            endChat()
            return false
        }
        run.start(skill)
        metrics.count("learn")
        schedule()
        refresh?.invoke()
        return true
    }

    internal fun lessonSpeaking(token:Long) {
        if (learning!=null && isCurrentTurn(token) && !asleep) {
            phase=Phase.TALK
            updateWakePolicy()
        }
    }

    private fun learningStep():Long {
        phase=Phase.PROCESSING
        val id=++turn
        updateWakePolicy()
        ear?.interruptible(id)
        return id
    }

    private fun stopLearning() {
        val run=learning ?: return
        learning=null
        run.close()
        am.abandonAudioFocus(focus)
        promote()
    }

    // A story owns its audio focus and engine. It never starts a microphone or a follow-up turn.
    internal fun tellStory(topic: String) {
        if (disposed || asleep || !visible || inParentPanel || chat.isNotEmpty() || story!=null ||
            !access.cloud || clock.expired(now())) return
        pause()
        releasePlayer()
        if (am.requestAudioFocus(focus,AudioManager.STREAM_MUSIC,AudioManager.AUDIOFOCUS_GAIN)
                != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            notice("现在不能播放，请稍后再试")
            return
        }
        val id=++turn
        requestedPlayback=false
        openPlayer=false
        cloudStory=true
        phase=Phase.PROCESSING
        chat="芽芽正在编故事…"
        updateWakePolicy()
        ear?.interruptible(id)
        storyTurn=id
        narrationOutput.start(id,voiceGain())
        if (runCatching { promote() }.isFailure) {
            endChat()
            return
        }
        refresh?.invoke()
        narration.story(id, topic)
    }
    fun beginChat(manual:Boolean=true){
        if (Reminders.signaling) return
        if(asleep || inParentPanel || restricted)return
        if(cloudStory || learning!=null){if(canInterrupt)interruptChat() else endChat();return}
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
        commands.begin()
        openPlayer=false
        requestedPlayback=false
        chat="我在听，你想听什么？"
        snapshot.remember(version,playing || autoPlay)
        pause(true)
        if(manual)capture()
        refresh?.invoke()
    }
    private fun notice(text:String){
        learning?.let { it.event("error"); return }
        conversations.cancel()
        releaseIntro(turn)
        phase=Phase.NOTICE
        voiceOutput.stop()
        val id=++turn
        updateWakePolicy()
        ear?.interruptible(id)
        callback.cancel(id-1)
        chat=text
        refresh?.invoke()
        h.postDelayed({if(!disposed && id==turn)endChat()},8000)
    }
    private fun submit(wav:ByteArray){
        if(!online || !capturing){wav.fill(0);endChat();return}
        val fromWake = wakeInputId == turn
        phase=Phase.PROCESSING
        commands.begin()
        val id=++turn
        updateWakePolicy()
        ear?.interruptible(id)
        voiceOutput.start(id,voiceGain())
        val canPause=playing || autoPlay || snapshot.pending(version) || interruptedContent
        mediaVersion=version
        chat="正在识别…";refresh?.invoke()
        callback.submit(id, wav, canPause, fromWake)
    }
    // A prepared player waits for the short spoken acknowledgement to drain.
    // The main looper owns both preparation and cancellation.
    private class Intro(val id:Long,val key:String,var prepared:Boolean=false)
    private var intro:Intro?=null
    internal fun sendReceipt(id:Long,key:String,result:String) = callback.receipt(id,key,result)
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
    internal fun replyToPlayer(id:Long,key:String,result:String){
        chat=commands.describe(result)
        val lastOp = commands.lastOp
        if(lastOp=="play_category" || lastOp=="play_match" || lastOp=="recommend"){
            val state=if(result.startsWith("{"))JSONObject(result).optString("status") else result
            requestedPlayback = state=="playing" || state=="pending" && autoPlay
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
    internal fun playbackReceipt() = when {
        playing -> "playing"
        autoPlay -> "pending"
        else -> "stopped"
    }

    internal fun pauseByVoice() {
        pause()
    }

    internal fun repeatCurrent() {
        selected?.let { play(it,queue.size,restore=false,subset=queue,radio=recommending) }
    }

    internal fun startRequestedStory(topic: String): Boolean {
        if (!visible || inParentPanel || !access.cloud ||
            !mobile.Mobile.validStoryTopic(topic)) return false
        discardInterrupted()
        endChat()
        tellStory(topic)
        return true
    }

    private fun onVoiceEvent(id: Long, type: String, event: JSONObject) {
        if (asleep || clock.expired(now())) return
        learning?.let { it.event(type,event.optString("payload")); return }
        if (cloudStory && type != "story_line" && type != "done" && type != "error") return
        when (type) {
            "stop_all", "pause_now", "sleep_now" -> {
                when {
                    mediaVersion != version -> endChat()
                    type == "sleep_now" -> sleep()
                    else -> stopAll(type == "stop_all")
                }
                return
            }
            "home" -> {
                if(visible && !restricted && !inParentPanel) onHomeRequest?.invoke() else endChat()
                return
            }
            "story_line" -> if (cloudStory) {
                chat = event.optString("payload")
                if (chat.isNotBlank() && countedReply != id) { countedReply = id; metrics.count("story") }
            }
            "final" -> {
                if (event.optString("payload").isNotBlank()) metrics.speech()
                conversations.begin(id,event.optString("payload"))
                clock.validSpeech(now())
                schedule()
                if (foreground) hold()
                chat = "回答中…"
            }
            "empty" -> {
                // Invalidate the trailing done event so it cannot open another follow-up.
                endChat()
                return
            }
            "brief", "wake_reply" -> chat = event.optString("payload")
            "text" -> {
                if (event.optString("payload").isNotBlank() && countedReply != id) {
                    countedReply = id
                    metrics.count("chat")
                }
                chat = (if (chat == "回答中…") "" else chat) + event.optString("payload")
            }
            "error" -> notice(when {
                cloudStory -> "故事停下了，请家长检查网络和密钥"
                event.optString("payload") == "timeout" -> "连接超时，请再试一次"
                else -> "语音服务不可用，请检查网络和密钥"
            })
            "wake_done" -> finishOutput(id,true)
            "done" -> {
                if (!cloudStory && chat != "回答中…") conversations.finish(id,chat) else conversations.cancel()
                finishOutput(id,false)
            }
            "command" -> commands.dispatch(id, event.optJSONObject("payload") ?: return, mediaVersion == version)
            else -> return
        }
        refresh?.invoke()
    }

    // Invalidate the pending intro and playback snapshot before ending the turn.
    // No delayed completion or interrupted lesson may restart audio after stop.
    fun stopAll(home: Boolean = true) {
        Reminders.dismissPlayback()
        requestedPlayback = false
        openPlayer = false
        version++
        snapshot.discard()
        discardInterrupted()
        cancelStory()
        save()
        releasePlayer()
        endChat()
        promote()
        sync()
        if (home && visible && !restricted && !inParentPanel) onHomeRequest?.invoke()
    }

    fun endChat(){
        conversations.cancel()
        val previous=turn++
        releaseIntro(previous)
        followWhenReady=null
        if(requestedPlayback && chat.isNotEmpty() && !asleep){
            openPlayer=playing || autoPlay || snapshot.pending(version)
        }
        voiceOutput.stop()
        if (cloudStory) stopNarration()
        stopLearning()
        val wasChat=chat.isNotEmpty()
        phase=Phase.STANDBY
        updateWakePolicy()
        chat="";ear?.reset()
        clock.finishSpeech()
        if(playing && wasChat){
            musicScale=.2f
            h.removeCallbacks(restoreVolume)
            h.post(restoreVolume)
        }
        schedule()
        callback.cancel(previous)
        if(resumeInterrupted())return
        if(snapshot.restore(version) && !asleep){
            resume()
        }
        refresh?.invoke()
    }
    fun sleep(){
        if(asleep)return
        discardInterrupted()
        asleep=true;playStart=PlayStart();openPlayer=false
        updateTime(true)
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
        conversations.stopCleanup()
        AccessSchedule.listener = null
        unregisterReceiver(wifiReceiver)
        Reminders.listener = null
        unregisterReceiver(screen)
        disposed=true;refresh=null
        sleep();metrics.close();media.release()
        h.removeCallbacksAndMessages(null)
        io.execute{conversations.close();db.close()};io.shutdown();recorder.shutdown();narration.close();callback.close()
        super.onDestroy()
    }
}
