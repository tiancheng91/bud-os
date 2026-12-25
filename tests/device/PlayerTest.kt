package net.appsvc.bud.test
import android.app.*
import android.content.*
import android.os.*
import net.appsvc.bud.*
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.io.File

class PlayerTest:Instrumentation() {
    private val memory=StringBuilder()
    private var expected=""
    private var quick=false
    override fun onCreate(arguments:Bundle?) {
        super.onCreate(arguments)
        expected=arguments?.getString("device") ?: DeviceProfile(targetContext.assets).id
        quick=arguments?.getString("quick")=="true"
        start()
    }
    private fun verifyLocal() {
        val ctx=targetContext
        val profile=DeviceProfile(ctx.assets)
        check(profile.key(24)=="louder" && profile.idleMinutes==15)
        check(profile.id==expected)
        if(expected=="d10")check(!profile.contain && profile.key(79)=="talk" && profile.bufferBytes==6400)
        if(expected=="generic")check(profile.contain && profile.key(79).isEmpty() && profile.bufferBytes==3200)
        val key=ParentKey(ctx)
        check(key.fingerprint==null){"use an empty AVD"}
        val marker="offline-test-"+System.nanoTime()
        try{
            key.replace(marker.toByteArray())
            val reopened=ParentKey(ctx)
            check(reopened.withKey{it.contentEquals(marker.toByteArray())})
            check(!ctx.getSharedPreferences("bud_credentials",0).all.toString().contains(marker))
            key.replace((marker+"-2").toByteArray())
            check(reopened.withKey{it.contentEquals((marker+"-2").toByteArray())})
        }finally{key.clear()}
        check(key.fingerprint==null && runCatching{key.withKey{true}}.isFailure)
        val gate=SpeechGate(ctx.assets,profile.vadThreshold)
        try{
            val samples=FloatArray(80000)
            fun count():Int{
                gate.start(false)
                var count=0
                for(i in samples.indices step 320){
                    val wave=gate.accept(samples.copyOfRange(i,i+320))
                    if(wave!=null){
                        check(wave.size in 5164..480044 && String(wave,0,4)=="RIFF")
                        count++
                    }
                }
                check(gate.finished)
                return count
            }
            check(count()==0){"silence"}
            for(i in 3200..3519)samples[i]=if(i%2==0).75f else -.75f
            check(count()==0){"impulse"}
            samples.fill(0f)
            val id=ctx.resources.getIdentifier("story_hands","raw",ctx.packageName)
            val pcm=ByteBuffer.wrap(ctx.resources.openRawResource(id).use{it.readBytes()}).order(ByteOrder.LITTLE_ENDIAN)
            pcm.position(44)
            var offset=6400
            while(pcm.remaining()>1){
                val value=pcm.short/32768f
                repeat(2){samples[offset++]=value}
            }
            check(count()==1){"speech"}
        }finally{gate.release()}
    }

    override fun onStart() {
        val report=Bundle()
        try {
            verifyLocal()
            report.putString("device","PASS $expected profile, Keystore replace/reopen/clear, TEN VAD 0/0/1")
            if(quick){
                report.putString("result","PASS device checks")
                finish(Activity.RESULT_OK,report)
                return
            }
            verify()
            report.putString("pss_kib",memory.toString())
            report.putString("result","PASS parent idle timer, offline MediaPlayer, pause, SQLite, resume, sleep, metadata, favorite, recommendation, skip, story default-off/timeout/response/last-stop/cancel")
            finish(Activity.RESULT_OK,report)
        } catch (e:Throwable) {
            report.putString("result","FAIL "+android.util.Log.getStackTraceString(e))
            finish(Activity.RESULT_CANCELED,report)
        }
    }
    private fun <T> withLibrary(ctx:Context, block:(Library)->T):T {
        val db=Library(ctx)
        return try{block(db)} finally{db.close()}
    }
    private fun verify(){
        val ctx=targetContext

        val latch=CountDownLatch(1)
        lateinit var session:Session
        val conn=object:ServiceConnection{
            override fun onServiceConnected(n:ComponentName,b:IBinder){
                session=(b as Session.Local).session
                latch.countDown()
            }
            override fun onServiceDisconnected(n:ComponentName){}
        }
        val file=File(ctx.filesDir,"silence.wav")
        val size=32000*40
        val data=ByteBuffer.allocate(size+44).order(ByteOrder.LITTLE_ENDIAN)
        data.put("RIFF".toByteArray()).putInt(size+36).put("WAVEfmt ".toByteArray())
            .putInt(16).putShort(1).putShort(1).putInt(16000).putInt(32000).putShort(2).putShort(16)
            .put("data".toByteArray()).putInt(size)
        file.writeBytes(data.array())
        val uri=android.net.Uri.fromFile(file).toString()
        val song=withLibrary(ctx){db->
            db.writableDatabase.execSQL("INSERT OR REPLACE INTO media(uri,title,cat) VALUES(?,?,0)",
                arrayOf(uri,"英文童谣 磨耳朵"))
            db.completeMetadata()
            val row=db.songs().single{it.uri==uri}
            check(row.scene=="磨耳朵" && row.language=="英文" && !row.needsTagging)
            db.setFavorite(uri,false)
            db.updateTags(uri,"芽芽专辑","","","双语")
            db.songs().single{it.uri==uri}.also{check(it.language=="双语"&&it.scene=="磨耳朵")}
        }
        val screen=startActivitySync(Intent(ctx,Home::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        check(ctx.bindService(Intent(ctx,Session::class.java),conn,Context.BIND_AUTO_CREATE))
        check(latch.await(25,TimeUnit.SECONDS))
        fun awaitState(name:String,ready:()->Boolean){
            repeat(200){
                var ok=false
                runOnMainSync { ok=ready() }
                if(ok)return
                Thread.sleep(100)
            }
            error(name+" "+session.status)
        }
        fun capture(name:String) {
            waitForIdleSync()
            val usage=Debug.MemoryInfo()
            Debug.getMemoryInfo(usage)
            memory.append(name+"="+usage.totalPss+" ")
            runOnMainSync {
                val v=screen.window.decorView
                check(v.width>0 && v.height>0)
                val bitmap=android.graphics.Bitmap.createBitmap(v.width,v.height,android.graphics.Bitmap.Config.ARGB_8888)
                v.draw(android.graphics.Canvas(bitmap))
                File(ctx.filesDir,"$name.png").outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it) }
                bitmap.recycle()
            }
        }
        try{
            waitForIdleSync()
            awaitState("catalog"){session.songs.any{it.uri==uri}}
            runOnMainSync{
                check(session.idleMinutes==15)
                session.setIdleMinutes(30)
                check(session.idleMinutes==30&&session.prefs.getInt("idleMinutes",0)==30)
                session.setIdleMinutes(15)
                check(runCatching{session.setIdleMinutes(0)}.isFailure)
            }
            capture("desktop")
            runOnMainSync{session.beginChat()}
            awaitState("mock"){session.chat.contains("亮面")}
            capture("dialog")
            runOnMainSync{session.endChat()}
            runOnMainSync{session.askLibrary("猜你喜欢")}
            awaitState("recommend"){session.selected?.uri==uri&&session.playing&&session.chat.isEmpty()}
            runOnMainSync{session.toggleFavorite()}
            awaitState("favorite"){session.selected?.favorite==true}
            withLibrary(ctx){ db->
                check(searchText(db.songs(),"收藏 双语 磨耳朵").any{it.uri==uri})
                check(db.history().getValue(uri).plays>0)
            }
            awaitState("play"){session.playing&&session.position>200}
            runOnMainSync {
                val view=screen.findViewById<android.view.ViewGroup>(android.R.id.content).getChildAt(0) as android.view.ViewGroup
                (0 until view.childCount).map{view.getChildAt(it)}.first{it.isClickable && it.top > 240 && it.width > 190}.performClick()
            }
            capture("player")
            runOnMainSync{session.pause()}
            val db=Library(ctx)
            try{awaitState("progress"){!session.playing&&db.position(song)>0}} finally {db.close()}
            runOnMainSync{session.play(song,1,true)}
            awaitState("resume"){session.playing&&session.position>100}
            runOnMainSync{session.skip(1)}
            withLibrary(ctx){db->awaitState("skip"){(db.history()[uri]?.skips ?: 0)>0}}
            val episodes=(1..2).map { n->
                val episode=File(ctx.filesDir,"story$n.wav")
                val short=data.array().copyOf(32000+44)
                ByteBuffer.wrap(short).order(ByteOrder.LITTLE_ENDIAN).putInt(4,32036).putInt(40,32000)
                episode.writeBytes(short)
                val key=android.net.Uri.fromFile(episode).toString()
                withLibrary(ctx){db->
                    db.writableDatabase.execSQL("INSERT OR REPLACE INTO media(uri,title,cat) VALUES(?,?,2)",
                        arrayOf(key,"小猫 第${n}集"))
                    db.completeMetadata()
                    val story=db.songs().single{it.uri==key}
                    check(story.question.contains("小猫"))
                    val custom="我们一起拍拍小手，好吗？"
                    db.updateTags(key,"","","",question=custom)
                    check(db.songs().single{it.uri==key}.question==custom)
                    db.updateTags(key,"","","")
                    db.writableDatabase.delete("media","uri=?",arrayOf(key))
                    story
                }
            }
            fun startStory(enabled:Boolean)=runOnMainSync{
                if(enabled)session.prefs.edit().putBoolean("storyInteraction",true).apply()
                else session.prefs.edit().remove("storyInteraction").apply()
                session.play(episodes.first(),2,false,episodes)
            }
            startStory(false)
            awaitState("default-off"){session.selected==episodes.last() && session.playing && session.story==null}
            startStory(true)
            awaitState("first prompt"){session.story?.waiting==true && session.selected==episodes.first()}
            val start=SystemClock.elapsedRealtime()
            capture("story")
            awaitState("story timeout"){session.selected==episodes.last()}
            val waited=SystemClock.elapsedRealtime()-start
            check(waited>=7300){"story advanced too early $waited"}
            memory.append("timeout_observed_ms=$waited ")
            awaitState("last prompt"){session.story?.waiting==true && session.lastInQueue}
            runOnMainSync{session.answerStory();session.answerStory()}
            awaitState("story ended"){session.story==null && !session.playing && session.selected==episodes.last()}
            startStory(true)
            awaitState("interrupt prompt"){session.story!=null}
            runOnMainSync{session.pause()}
            awaitState("story canceled"){session.story==null && !session.playing}
            runOnMainSync{session.prefs.edit().remove("storyInteraction").apply()}
            episodes.forEach{File(android.net.Uri.parse(it.uri).path!!).delete()}
            runOnMainSync{session.sleep()}
            awaitState("sleep"){session.asleep&&!session.playing&&!session.listening}
        }finally{
            ctx.unbindService(conn)
            runOnMainSync{screen.finish()}
            withLibrary(ctx){db->
                db.writableDatabase.delete("media","uri=?",arrayOf(uri))
                db.writableDatabase.delete("listening","identity=?",arrayOf(uri))
                db.updateTags(uri,"","","")
                db.setFavorite(uri,false)
            }
            file.delete()
        }
    }
}
