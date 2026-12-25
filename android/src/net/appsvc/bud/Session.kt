@file:Suppress("DEPRECATION")
package net.appsvc.bud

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
        clock=Clock(now(),value)
        if(foreground)hold()
        if(playing||story!=null)volume()
        schedule()
    }
    private var generation=0L
    private var engine: Engine?=null
    private var ear: Ear?=null
    @Volatile private var turn=0L
    private var acknowledged=""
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
            if(intent.action==Intent.ACTION_SCREEN_OFF && screenMicOnly && ear!=null) microphone(false)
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
        clock=Clock(now(),idleMinutes)
        media.setCallback(object:MediaSession.Callback(){
            override fun onPlay(){if(!asleep){touch();resume()}}
            override fun onPause(){touch();pause()}
            override fun onSkipToNext(){touch();skip(1)}
            override fun onSkipToPrevious(){touch();skip(-1)}
            override fun onStop(){sleep()}
        },h)
        registerReceiver(screen,IntentFilter(Intent.ACTION_SCREEN_OFF))
        reload()
        schedule()
    }
    private val tick=object:Runnable {
        override fun run(){
            if(disposed||asleep)return
            val n=now()
            if(clock.expired(n)){sleep();return}
            if(playing && n>=lastSave+saveInterval())save()
            if((playing || story!=null) && clock.deadline-n<=3000)volume()
            schedule()
        }
    }
    private fun saveInterval()=if(selected?.category==2)device.storySaveMs else device.musicSaveMs
    private fun schedule(){
        h.removeCallbacks(tick)
        if(asleep || disposed)return
        val write=if(playing)lastSave+saveInterval() else null
        h.postDelayed(tick,clock.nextDelay(now(),playing||story!=null,write))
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
    fun playRecommended():Boolean {
        val items=recommend(songs,history,now())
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
            clock=Clock(now(),idleMinutes);asleep=false
        }else{
            val fading=clock.gain(now())<1f
            clock.touch(now())
            if(fading)volume()
        }
        schedule()
        if(foreground)hold()
    }
    private fun hold(){
        val left=clock.deadline-now()
        if(left>0)lock.acquire(left+1500)
    }
    private fun promote(){
        if(ear==null&&player==null&&story==null){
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
            .setContentText(if(ear!=null)"本地唤醒已开启" else "本地播放器")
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
        player?.release();player=null;ready=false;playing=false;autoPlay=false
        media.isActive=false
        am.abandonAudioFocus(focus)
    }
    fun updateWakePolicy(){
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
            gain={clock.gain(now())*prefs.getInt("cap",device.volumeCap).coerceIn(0,100)/100f},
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
            if(autoPlay)resume() else sync()
        }
        runCatching{
            p.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
            p.setDataSource(this,Uri.parse(item.uri));p.prepareAsync()
        }.onFailure{failed()}
        refresh?.invoke()
    }
    fun resume(){
        if(story!=null){continueStory();return}
        if(asleep||clock.expired(now()))return
        if(player==null){
            val wasCounted=counted
            selected?.let{play(it,remaining=queue.size,restore=true,subset=queue,radio=recommending)}
            counted=wasCounted
            return
        }
        autoPlay=true
        if(!ready)return
        if(am.requestAudioFocus(focus,AudioManager.STREAM_MUSIC,AudioManager.AUDIOFOCUS_GAIN)!=AudioManager.AUDIOFOCUS_REQUEST_GRANTED){status="暂时不能播放";releasePlayer();promote();sync();return}
        volume()
        player?.start();playing=true;lastSave=now()
        if(!counted){feedback(false);counted=true}
        promote();sync()
    }
    fun pause(forVoice:Boolean=false){
        if(story!=null){cancelStory();releasePlayer();promote()}
        if(!forVoice){snapshot.discard();version++}
        autoPlay=false
        if(playing){player?.pause();playing=false;save()}
        sync()
        if(!forVoice && ear==null){releasePlayer();promote()}
    }
    fun toggle(){if(playing||autoPlay)pause() else resume()}
    fun skip(dir:Int,manual:Boolean=true){
        if(queue.isEmpty())return
        val i=queue.indexOfFirst{it.uri==selected?.uri}
        if(manual&&dir>0&&playing&&position<15_000)feedback(true)
        if(dir>0&&selected?.category==2&&i==queue.lastIndex){pause();return}
        if(dir>0 && i==queue.lastIndex && recommending && playRecommended())return
        play(queue[(i+dir+queue.size)%queue.size],remaining=queue.size,subset=queue,radio=recommending)
    }
    fun volume(delta:Int=0){
        val cap=prefs.getInt("cap",device.volumeCap).coerceIn(0,100)
        if(delta!=0){
            val max=am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            val v=am.getStreamVolume(AudioManager.STREAM_MUSIC)
            am.setStreamVolume(AudioManager.STREAM_MUSIC,(v+delta).coerceIn(0,max*cap/100),AudioManager.FLAG_SHOW_UI)
        }
        val gain=clock.gain(now())*cap/100f
        player?.setVolume(gain,gain)
        story?.volume()
    }

    // Must be called from a visible, permission-checked Activity.
    fun microphone(enable:Boolean){
        if(!enable){
            generation++;ear?.close();ear=null;listening=false
            endChat();worker.execute{engine?.close();engine=null};promote();return
        }
        if(ear!=null||asleep)return
        val tag=++generation
        val source=Ear(assets,device){name,data,captureId->h.post{
            if(tag!=generation||disposed||asleep||clock.expired(now()))return@post
            if(captureId!=null && (captureId!=turn || !capturing))return@post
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
                "ack"->acknowledgeWake()
                "wav"->if(chat.isNotEmpty() && data!=null){
                    if(online)submit(data)
                    else { data.fill(0);notice("在线对话未开启，请家长设置") }
                }
                "quiet"->endChat()
                "failed"->{
                    val active=chat.isNotEmpty()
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
    private val voiceOutput=VoiceOutput()
    var capturing=false;private set
    val micLevel get()=if(capturing)ear?.level ?: 0f else 0f

    fun resetVoice(){
        if(chat.isNotEmpty())endChat()
        worker.execute{engine?.close();engine=null}
    }
    val wakeSuppressed get()=playing && prefs.getBoolean("buttonDuringPlayback",false)
    val micStarting get()=ear!=null && !listening
    private val wakeClip by lazy { resources.openRawResource(R.raw.wake_here).use{it.readBytes()} }

    // One bundled, reusable clip. The recorder stays busy while the speaker
    // drains. Cancellation changes the turn ID and stops the audio immediately.
    private fun acknowledgeWake(){
        capturing=false
        val id=++turn
        chat="我在"
        refresh?.invoke()
        voiceOutput.start(id,prefs.getInt("cap",device.volumeCap)/100f)
        worker.execute {
            if(id!=turn)return@execute
            val delay=runCatching{
                voiceOutput.write(id,wakeClip)
                voiceOutput.finish(id)
            }.getOrDefault(180L)
            h.postDelayed({
                if(disposed || asleep || id!=turn)return@postDelayed
                voiceOutput.stop()
                if(!online || !listening || clock.expired(now()))endChat()
                else {
                    chat="我在听，你想听什么？"
                    capture(follow=true)
                }
            },delay)
        }
    }
    private fun capture(follow:Boolean=false,afterWake:Boolean=false){
        if(!listening || (!online && !afterWake) || asleep || disposed)return
        capturing=true
        ear?.listen(turn,follow,afterWake)
        refresh?.invoke()
    }
    fun beginChat(manual:Boolean=true){
        if(asleep)return
        if(chat.isNotEmpty()){endChat();return}
        if((manual && !online) || !listening){
            if(!manual){ear?.reset();return}
            notice(when{
                !online -> "在线对话未开启，请家长设置"
                ear!=null -> "麦克风正在准备，请稍后再试"
                else -> "麦克风未开启，请家长设置"
            })
            return
        }
        snapshot.remember(version,playing)
        pause(true)
        chat="我在听，你想听什么？"
        if(manual)capture()
        refresh?.invoke()
    }
    private fun notice(text:String){
        capturing=false
        voiceOutput.stop()
        val id=++turn
        worker.execute{engine?.cancel(id-1)}
        chat=text
        refresh?.invoke()
        h.postDelayed({if(!disposed && id==turn)endChat()},8000)
    }
    private fun submit(wav:ByteArray){
        if(!online || !capturing)return
        capturing=false
        val id=++turn
        voiceOutput.start(id,prefs.getInt("cap",device.volumeCap)/100f)
        chat="正在识别…";refresh?.invoke()
        worker.execute {
            runCatching{
                if(id!=turn || !online)return@execute
                val agent=engine ?: VoiceProfile.open(this,callback).also{engine=it}
                if(id!=turn || !online)return@execute
                agent.startTurn(id)
                agent.submitWav(id,wav)
            }.onFailure{h.post{if(id==turn&&!disposed)notice("请家长检查语音设置和密钥")}}
            wav.fill(0)
        }
    }
    private fun receipt(result:String):String {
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
    private val callback=object:Callback {
        override fun onPCM(id:Long,pcm:ByteArray) {
            if(id!=turn)return
            runCatching { voiceOutput.write(id,pcm) }.onFailure {
                h.post { if(!disposed && id==turn)notice("暂时无法播放语音") }
            }
        }
        override fun onEvent(value:String){
            val obj=JSONObject(value)
            val id=obj.getLong("turn_id")
            h.post{
                if(disposed||asleep||turn!=id||clock.expired(now()))return@post
                when(obj.getString("type")){
                    "final"->{
                        clock.validSpeech(now());schedule();if(foreground)hold()
                        chat="回答中…"
                    }
                    "empty"->chat="没听清，请再说一次"
                    "text"->chat=(if(chat=="回答中…")"" else chat)+obj.getString("payload")
                    "error"->notice(if(obj.optString("payload")=="timeout")"连接超时，请再试一次"
                        else "语音服务不可用，请检查网络和密钥")
                    "done"->{
                        if(playing || autoPlay){endChat();return@post}
                        val delay=runCatching{voiceOutput.finish(id)}.getOrDefault(0L)
                        h.postDelayed({
                            if(!disposed && id==turn && !asleep){
                                voiceOutput.stop()
                                if(listening && online)capture(true) else endChat()
                            }
                        },delay)
                    }
                    "command"->{
                        val data=obj.getJSONObject("payload")
                        val key=data.getString("command_id")
                        if(acknowledged==key)return@post
                        acknowledged=key
                        val result=control(data)
                        if(id!=turn)return@post
                        chat=receipt(result)
                        worker.execute{runCatching{engine?.submitToolResult(id,key,result)}}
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
            "next"->skip(1)
            "prev"->skip(-1)
            "resume"->resume()
            "pause"->pause()
            "repeat"->selected?.let{play(it,queue.size,restore=false,subset=queue,radio=recommending)}
            "quieter"->volume(-1)
            "louder"->volume(1)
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
        val previous=turn++
        capturing=false;voiceOutput.stop()
        chat="";ear?.reset()
        worker.execute{engine?.cancel(previous)}
        if(snapshot.restore(version)&&!asleep)resume()
        refresh?.invoke()
    }
    fun sleep(){
        if(asleep)return
        asleep=true;counted=false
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
        unregisterReceiver(screen)
        disposed=true;refresh=null
        sleep();media.release()
        h.removeCallbacksAndMessages(null)
        io.execute{db.close()};io.shutdown();recorder.shutdown();worker.shutdown()
        super.onDestroy()
    }
}
