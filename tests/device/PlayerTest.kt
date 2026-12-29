package net.appsvc.bud.test
import android.app.*
import android.content.*
import android.os.*
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import net.appsvc.bud.reminders.Reminders
import net.appsvc.bud.reminders.ReminderClip
import net.appsvc.bud.voice.Skill
import net.appsvc.bud.voice.ChildAge
import net.appsvc.bud.Home
import net.appsvc.bud.Session
import net.appsvc.bud.learning.GrowthLog
import net.appsvc.bud.learning.LearningPrefs
import net.appsvc.bud.catalog.Library
import net.appsvc.bud.catalog.Song
import net.appsvc.bud.learning.Lesson
import net.appsvc.bud.catalog.completeMetadata
import net.appsvc.bud.catalog.searchText
import net.appsvc.bud.device.DeviceProfile
import net.appsvc.bud.parent.ParentKey
import net.appsvc.bud.parent.ParentTransfer
import net.appsvc.bud.ui.parent.TransferCard
import net.appsvc.bud.ui.child.LauncherPage
import net.appsvc.bud.ui.Viewport
import net.appsvc.bud.voice.SpeechGate
import net.appsvc.bud.voice.VoiceProfile
import net.appsvc.bud.voice.VoiceOutput
import net.appsvc.bud.ui.child.ListeningWave
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.io.File

class PlayerTest:Instrumentation() {
    private val memory=StringBuilder()
    private var expected=""
    private var quick=false
    private var reminderProbe=false
    override fun onCreate(arguments:Bundle?) {
        super.onCreate(arguments)
        expected=arguments?.getString("device") ?: DeviceProfile(targetContext.assets).id
        reminderProbe=arguments?.getString("reminderProbe")=="true"
        quick=arguments?.getString("quick")=="true"
        start()
    }
    private fun verifyLocal() {
        val ctx=targetContext
        val request="""{"op":"reminder_set","seconds":600}"""
        check(mobile.Mobile.planReminder(request, "[]", "Asia/Shanghai",28800L,1000L).contains("601000"))
        // A six-second cue crosses multiple encrypted blocks and the old five-second limit.
        val file = File(ctx.cacheDir,"reminder-test.tmp")
        try {
            val pcm = ByteArray(4000) { (it % 251).toByte() }
            ReminderClip.write(file,{ true }) { sink ->
                repeat(75) { check(sink.appendAudio(pcm)) }
            }
            var received = 0
            file.inputStream().use { input ->
                ReminderClip.read(java.io.DataInputStream(input)) { chunk ->
                    check(chunk.indices.all { chunk[it] == pcm[(received+it)%pcm.size] })
                    received += chunk.size
                }
            }
            check(received == 75 * pcm.size)
        } finally { file.delete() }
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
            // Construct the packaged profile through JNI without making a request.
            val callback=object:mobile.Callback, mobile.PlaybackGate {
                override fun awaitPlayback(id:Long)=error("unexpected playback")
                override fun onPCM(id:Long,pcm:ByteArray)=error("unexpected PCM")
                override fun onEvent(value:String)=error("unexpected request")
            }
            val prefs=ctx.getSharedPreferences("bud",0)
            check(runCatching{VoiceProfile.open(ctx,callback)}.isFailure)
            try {
                prefs.edit().putBoolean(VoiceProfile.ONLINE,true).putBoolean("useMiniMax",true).apply()
                check(runCatching{VoiceProfile.open(ctx,callback)}.isFailure)
                VoiceProfile.migrate(prefs)
                check(!prefs.getBoolean(VoiceProfile.ONLINE,true) && !prefs.contains("useMiniMax"))
                check(runCatching{VoiceProfile.open(ctx,callback)}.isFailure)
                prefs.edit().putBoolean(VoiceProfile.ONLINE,true).putBoolean("useMiniMax",false).apply()
                VoiceProfile.migrate(prefs)
                VoiceProfile.migrate(prefs)
                check(prefs.getBoolean(VoiceProfile.ONLINE,false) && !prefs.contains("useMiniMax"))
                val defaults = Skill.entries.filter { it.enabled(prefs) }.map { it.id }.toSet()
                check(defaults == setOf("why","speak","english","clock","calculator"))
                check(!prefs.getBoolean(VoiceProfile.CLOUD,false))
                val engine = VoiceProfile.open(ctx,callback)
                try {
                    // Verify the Android skill IDs against the packaged Go registry without any HTTP call.
                    engine.setSkills("baby", (Skill.entries.map { it.id } + "storybook").joinToString(","))
                    check(runCatching { engine.setSkills("baby", "unknown_skill") }.isFailure)
                } finally { engine.close() }
            } finally {
                prefs.edit().remove(VoiceProfile.ONLINE).remove("useMiniMax").apply()
            }
            check(reopened.withKey{it.contentEquals((marker+"-2").toByteArray())})
        }finally{key.clear()}
        check(key.fingerprint==null && runCatching{key.withKey{true}}.isFailure)
        val output=VoiceOutput()
        try {
            output.start(2L,0f)
            output.write(1L,ByteArray(4096))
            check(output.finish(1L)==0L)
            output.write(2L,ByteArray(24000))
            check(!output.awaitPlayback(1L))
            check(output.awaitPlayback(2L))
            check(output.finish(2L)>=180L)
        } finally { output.stop() }
        runOnMainSync {
            var input=0f
            val bars=ListeningWave(ctx,true){input}
            bars.visibility=View.VISIBLE
            bars.layout(0,0,240,48)
            fun pixels():Int {
                val bitmap=android.graphics.Bitmap.createBitmap(240,48,android.graphics.Bitmap.Config.ARGB_8888)
                bars.draw(android.graphics.Canvas(bitmap))
                val count=(0 until 240).sumOf{x-> (0 until 48).count{y-> bitmap.getPixel(x,y)!=0}}
                bitmap.recycle()
                return count
            }
            val quiet=pixels()
            input=1f
            check(quiet>0 && pixels()>quiet)
        }
        val gate=SpeechGate(ctx.assets,profile.vadThreshold)
        try{
            val samples=FloatArray(128000)
            fun count(keyword:Boolean=false):Int{
                gate.start(false,keyword)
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
            check(count()==0 && !gate.needsReply){"manual silence"}
            gate.start(false,afterReply=true)
            repeat(400) { check(gate.accept(FloatArray(320))==null && !gate.needsReply) }
            check(gate.finished)
            gate.start(false,true)
            val zero=FloatArray(320)
            repeat(44) { check(gate.accept(zero)==null && !gate.finished) }
            check(gate.accept(zero)==null && gate.finished && gate.needsReply)
            gate.start(true)
            repeat(400) { check(gate.accept(zero)==null && !gate.needsReply) }
            check(gate.finished)
            gate.start(true,false,4,followDeadline=0L)
            check(gate.accept(zero)==null && gate.finished && !gate.needsReply && !gate.heard)
            gate.start(true,false,4)
            repeat(199){check(gate.accept(zero)==null && !gate.finished)}
            check(gate.accept(zero)==null && gate.finished && !gate.needsReply)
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
            check(count(true)==1 && !gate.needsReply){"continuous command was interrupted"}
        }finally{gate.release()}
    }

    override fun onStart() {
        val report=Bundle()
        try {
            if (reminderProbe) {
                val ctx = targetContext
                val prefs = ctx.getSharedPreferences("bud",0)
                check(!prefs.getBoolean(VoiceProfile.ONLINE,false) && !Skill.REMINDER.enabled(prefs))
                check(ctx.getSharedPreferences("reminders",0).all.isEmpty())
                check(Reminders.exact(ctx))
                prefs.edit().putBoolean(Skill.REMINDER.key,true).commit()
                val reply = LinkedBlockingQueue<String>()
                val command = org.json.JSONObject().put("op","reminder_set").put("note","喝水").put("seconds",30)
                Reminders.command(ctx,command,{true}) { reply.add(it) }
                check(reply.poll(15,TimeUnit.SECONDS)?.startsWith("记好啦")==true)
                report.putString("result","ARMED")
                finish(Activity.RESULT_OK,report)
                return
            }
            verifyLocal()
            report.putString("device","PASS $expected profile, Keystore, DeepSeek migration, AudioTrack, level meter, TEN VAD 0/0/1")
            if(quick){
                report.putString("result","PASS device checks")
                finish(Activity.RESULT_OK,report)
                return
            }
            verify()
            report.putString("pss_kib",memory.toString())
            report.putString("result","PASS learning, growth, offline cards, local nursery, birthday, skills, reminder set/list/cancel/delivery, stage selection, cloud story opt-in and offline cancellation, single system volume, recommendation preview, encrypted history, voice pause preserves page, presets, timer, volume, voice follow-up, stale callbacks, interrupt, mascot detach, parent idle timer, offline MediaPlayer, pause, SQLite, resume, sleep, metadata, favorite, recommendation, skip, story default-off/timeout/response/last-stop/cancel")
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
            db.upsert(Song(uri,"英文童谣 磨耳朵",0))
            db.completeMetadata()
            val row=db.songs().single{it.uri==uri}
            check(row.scene=="磨耳朵" && row.language=="英文" && !row.needsTagging)
            db.setFavorite(uri,false)
            db.updateTags(uri,"芽芽专辑","","","双语")
            db.songs().single{it.uri==uri}.also{check(it.language=="双语"&&it.scene=="磨耳朵")}
        }
        // Keep the disposable playback fixture independent of wall time and Wi-Fi.
        ctx.getSharedPreferences("bud",0).edit().putBoolean("access.enabled",false)
            .putBoolean("access.wifi",false).commit()
        val screen=startActivitySync(Intent(ctx,Home::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        check(ctx.bindService(Intent(ctx,Session::class.java),conn,Context.BIND_AUTO_CREATE))
        check(latch.await(25,TimeUnit.SECONDS))
        fun awaitState(name:String,ready:()->Boolean){
            repeat(if(name=="parent gate") 500 else 200){
                var ok=false
                runOnMainSync { ok=ready() }
                if(ok)return
                Thread.sleep(100)
            }
            error(name+" "+session.status)
        }
        fun find(name:String, view:View=screen.window.decorView):View? {
            if(view.visibility!=View.VISIBLE)return null
            if(view.contentDescription?.toString()==name || (view as? TextView)?.text?.toString()==name)return view
            if(view is ViewGroup) for(i in 0 until view.childCount)find(name,view.getChildAt(i))?.let{return it}
            return null
        }
        fun click(vararg names:String) = runOnMainSync {
            for(name in names){
                var target=checkNotNull(find(name)){"missing $name"}
                while(!target.isClickable)target=target.parent as? View ?: error("no action for $name")
                check(target.performClick())
            }
        }
        fun capture(name:String,dims:Pair<Int,Int>?=null) {
            waitForIdleSync()
            val usage=Debug.MemoryInfo()
            Debug.getMemoryInfo(usage)
            memory.append(name+"="+usage.totalPss+" ")
            runOnMainSync {
                val v=if(dims==null)screen.window.decorView else {
                    val (w,h)=dims
                    val preview=LauncherPage(screen as Home,session,Viewport(w,h,1f)).build()
                    preview.measure(View.MeasureSpec.makeMeasureSpec(w,View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(h,View.MeasureSpec.EXACTLY))
                    preview.layout(0,0,w,h)
                    check((find("展开家长入口",preview)?.width?:0)>0)
                    preview
                }
                check(v.width>0 && v.height>0)
                val bitmap=android.graphics.Bitmap.createBitmap(v.width,v.height,android.graphics.Bitmap.Config.ARGB_8888)
                v.draw(android.graphics.Canvas(bitmap))
                File(ctx.filesDir,"$name.png").outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it) }
                bitmap.recycle()
            }
        }
        check(!session.prefs.contains("pin")){"requires fresh disposable emulator"}
        try{
            waitForIdleSync()
            awaitState("catalog"){session.songs.any{it.uri==uri}}
            runOnMainSync{
                check(session.idleMinutes==5)
                session.setIdleMinutes(30)
                check(session.idleMinutes==30&&session.prefs.getInt("idleMinutes",0)==30)
                session.setIdleMinutes(15)
                check(runCatching{session.setIdleMinutes(0)}.isFailure)
            }
            session.prefs.edit().putBoolean("reduceMotion",true).apply()
            awaitState("content by default"){find("展开家长入口")!=null}
            runOnMainSync { (screen as Home).dim() }
            awaitState("quiet after idle"){find("黑屏听音，麦克风已关闭，双击打开桌面")!=null}
            capture("quiet")
            click("黑屏听音，麦克风已关闭，双击打开桌面")
            awaitState("desktop revealed"){find("展开家长入口")!=null}
            session.prefs.edit().putBoolean("quietScreen",false).apply()
            capture("desktop")
            runOnMainSync { check(find("麦克风已关闭")!=null) }
            click("推荐歌单")
            awaitState("recommendation preview"){find("全部播放")!=null && !session.playing && find("为你挑选")!=null}
            capture("preview")
            click("返回")
            click("展开家长入口")
            runOnMainSync { check(find("进入家长中心") != null && find("家长解锁")==null) }
            capture("expanded")
            // Capturing on a software AVD can outlast the short lock expansion.
            var collapsed = false
            runOnMainSync { collapsed = find("进入家长中心") == null }
            if (collapsed) click("展开家长入口", "进入家长中心") else click("进入家长中心")
            capture("pin")
            click("1","2","3","4","确定","1","2","3","4","确定")
            awaitState("parent gate"){find("家长中心")!=null}
            runOnMainSync {
                check(session.wakeSuppressed)
                session.beginChat()
                check(session.chat.isEmpty())
            }
            capture("parents")
            val growth=GrowthLog.get(ctx)
            check(!session.prefs.getBoolean(LearningPrefs.MEMORY,false) &&
                !session.prefs.getBoolean(LearningPrefs.AI,false) &&
                !session.prefs.getBoolean(LearningPrefs.VOICE,false))
            val sample=Lesson("sounds","duck","小鸭在唱歌。嘎嘎，嘎嘎。",4000)
            growth.record(sample,false)
            click("启蒙与成长")
            capture("learning-settings")
            click("10 分钟","学习主题","小鸭")
            check(LearningPrefs.topic(session.prefs)=="duck" && LearningPrefs.minutes(session.prefs)==10)
            click("5 分钟","启蒙技能","英语启蒙")
            check("english" in LearningPrefs.enabled(session.prefs))
            click("恢复按龄推荐","返回","学习语音缓存")
            awaitState("empty learning cache"){find("已用 0 MiB")!=null}
            click("返回","记录陪伴内容","成长记录")
            awaitState("growth opt-in"){find("还没有成长记录")!=null}
            click("返回")
            growth.record(sample,false)
            growth.record(sample,false)
            growth.record(sample,true)
            click("成长记录")
            awaitState("completed and manual separated") {
                find("声音模仿 · 播完 2 次\n${sample.text}")!=null && find("声音模仿 · 共读 1 次\n${sample.text}")!=null
            }
            capture("growth")
            click("清空成长记录","确认清空")
            awaitState("growth erased"){find("还没有成长记录")!=null}
            click("返回","返回")
            val usage = net.appsvc.bud.voice.UsageLog.get(ctx)
            repeat(2) { usage.onUsage("asr_ms",600,0,0) }
            usage.onUsage("turn",1,0,0)
            usage.onUsage("story",1,0,0)
            usage.onUsage("tts",100,0,0)
            usage.onUsage("llm",40,60,12)
            click("AI 用量与费用")
            awaitState("usage loaded"){find("对话 1 轮    讲故事 1 篇") != null}
            check(!session.conversations.enabled)
            runOnMainSync {
                check(find("语音识别音频    1.2 秒") != null && find("识别计费估算    2 秒") != null)
            }
            capture("usage")
            click("前一天")
            awaitState("yesterday loaded"){find("对话 0 轮    讲故事 0 篇") != null && find("语音识别音频    0 秒") != null}
            click("今天")
            awaitState("today loaded"){find("语音生成    100 个计费字符") != null}
            click("返回")
            val settingsBefore = session.prefs.all
            click("使用帮助", "什么时候能直接说话？")
            runOnMainSync { check(find("按你现在的设置") != null && find("什么时候能直接说话？收起") != null) }
            capture("help")
            click("什么时候能直接说话？", "返回")
            check(session.prefs.all == settingsBefore)
            check(!session.prefs.getBoolean("storyInteraction",false))
            click("陪伴与技能")
            capture("skills")
            click("宝宝生日","保存生日")
            check(VoiceProfile.band(session.prefs) == "baby")
            click("宝宝生日","清除生日")
            check(!session.prefs.contains(ChildAge.KEY))
            click("英语启蒙")
            check(!Skill.ENGLISH.enabled(session.prefs))
            click("英语启蒙","定时提醒")
            check(!Skill.REMINDER.enabled(session.prefs))
            fun toggleAlarm() = runOnMainSync {
                fun toggle(v:View):Boolean {
                    if ((v as? TextView)?.text?.toString()=="定时提醒") {
                        var target=v
                        while(!target.isClickable) target=target.parent as? View ?: return false
                        return target.performClick()
                    }
                    if(v is ViewGroup) for(i in 0 until v.childCount) if(toggle(v.getChildAt(i))) return true
                    return false
                }
                check(toggle(screen.window.decorView))
            }
            toggleAlarm()
            check(Skill.REMINDER.enabled(session.prefs))
            fun alarm(op:String):String {
                val latch=CountDownLatch(1)
                var answer=""
                val data=org.json.JSONObject().put("op",op)
                if (op=="reminder_set") data.put("seconds",10)
                if (op!="reminder_list") data.put("note","喝水")
                Reminders.command(ctx,data,{true}) { answer=it; latch.countDown() }
                check(latch.await(15,TimeUnit.SECONDS))
                return answer
            }
            check(alarm("reminder_set")=="记好啦。")
            check(alarm("reminder_list").contains("喝水"))
            check(alarm("reminder_cancel")=="取消啦。")
            check(alarm("reminder_list")=="还没有提醒。")
            check(alarm("reminder_set").startsWith("记好啦"))
            awaitState("alarm delivered"){ctx.getSharedPreferences("reminders",0).all.isEmpty()}
            awaitState("alarm finished"){!Reminders.signaling}
            toggleAlarm()
            check(!Skill.REMINDER.enabled(session.prefs))
            click("返回","返回")
            click("AI 语音与对话")
            click("唤醒与休眠","返回")
            runOnMainSync { check(find("对话记录")!=null) }
            capture("voice-settings")
            check(VoiceProfile.mode(session.prefs) == "auto")
            check(find("自动")!=null && find("最近两轮")==null && find("长对话")==null)
            click("关闭")
            check(VoiceProfile.mode(session.prefs) == "off")
            click("自动")
            check(VoiceProfile.mode(session.prefs) == "auto")
            click("常用应答")
            capture("replies")
            runOnMainSync {
                check(find("在呀！") != null && find("好嘞！") != null)
                check(find("请先在 AI 语音与对话里保存密钥。") != null)
            }
            click("轻柔")
            runOnMainSync { check(find("我在。") != null && find("记好啦。") != null) }
            click("欢快","返回")
            check(!session.prefs.getBoolean(VoiceProfile.ONLINE,false))
            check(!session.prefs.getBoolean(VoiceProfile.CLOUD,false))
            click("返回","可用时间与内容","云故事","返回","AI 语音与对话")
            check(!session.prefs.getBoolean(VoiceProfile.CLOUD,false))
            for((label,id) in listOf("学说话" to "speak","爱探索" to "explore","听儿歌" to "listen")){
                click(label)
                check(session.prefs.getString("companionStage",null)==id)
                check(!session.prefs.getBoolean(VoiceProfile.ONLINE,false))
            }
            val log=session.conversations
            check(!log.enabled)
            runOnMainSync {
                log.begin(1,"未开启的记录")
                log.finish(1,"不能保存")
            }
            click("对话记录")
            awaitState("history disabled"){find("还没有对话记录")!=null}
            click("保存对话文字")
            runOnMainSync {
                log.begin(2,"过期的记录")
                log.finish(3,"忽略")
                log.cancel()
                log.begin(4,"你喜欢什么呀")
                log.finish(4,"我喜欢听雨呀！")
                log.finish(4,"不可重复")
            }
            click("返回","对话记录")
            awaitState("encrypted history"){find("你喜欢什么呀")!=null && find("过期的记录")==null && find("不可重复")==null}
            capture("history")
            click("清空记录","确认清空")
            awaitState("history cleared"){find("还没有对话记录")!=null && find("你喜欢什么呀")==null}
            click("保存对话文字","返回")
            check(!log.enabled)
            click("允许在线对话")
            check(!session.prefs.getBoolean("onlineVoice",false))
            check(find("MiniMax 密钥")==null && find("MiniMax 朗读")==null)
            click("DeepSeek 密钥")
            check(find("输入新密钥") != null)
            click("返回","返回")
            click("首页与动效","自己选","宝宝听","返回")
            runOnMainSync {
                val host = screen as Home
                val body = android.widget.LinearLayout(host).apply {
                    orientation = android.widget.LinearLayout.VERTICAL
                    setBackgroundColor(0xfff6f8f2.toInt())
                    setPadding(16,16,16,16)
                }
                val card = TransferCard(host, body, {}, {})
                val address = "http://192.168.100.125:52108"
                card.render(ParentTransfer.Status("等待连接", ParentTransfer.Link(address,"0625"),272,0))
                fun layout(width:Int) {
                    body.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(0,View.MeasureSpec.UNSPECIFIED))
                    body.layout(0,0,width,body.measuredHeight)
                }
                for(width in listOf(240,360)) {
                    layout(width)
                    val url = find(address,body) as TextView
                    check(url.paint.measureText(address)<=url.width && url.lineCount == 1)
                    // Measuring the string alone misses a centered URL scrolled out of view.
                    val bitmap = android.graphics.Bitmap.createBitmap(url.width, url.height,
                        android.graphics.Bitmap.Config.ARGB_8888)
                    url.draw(android.graphics.Canvas(bitmap))
                    val columns = (0 until url.width).filter { x ->
                        (0 until url.height).any { y -> android.graphics.Color.alpha(bitmap.getPixel(x,y)) > 80 }
                    }
                    check(columns.isNotEmpty() && columns.last()-columns.first() >= .9f*url.paint.measureText(address))
                    bitmap.recycle()
                    check(find("0",body)!=null && find("4:32",body)!=null)
                }
                val preview=android.graphics.Bitmap.createBitmap(body.width,body.height,android.graphics.Bitmap.Config.ARGB_8888)
                body.draw(android.graphics.Canvas(preview))
                File(ctx.filesDir,"transfer.png").outputStream().use {
                    preview.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)
                }
                preview.recycle()
                card.render(ParentTransfer.Status("传歌已关闭"))
                check(find(address,body)==null && !body.keepScreenOn)
            }
            click("播放音量")
            capture("volume")
            val audio=ctx.getSystemService(android.media.AudioManager::class.java)
            val music=android.media.AudioManager.STREAM_MUSIC
            val oldVolume=audio.getStreamVolume(music)
            val steps=audio.getStreamMaxVolume(music)
            fun systemPercent()=if(steps<=0)0 else (100*audio.getStreamVolume(music)+steps/2)/steps
            runOnMainSync {
                check(find("系统媒体音量")!=null && find("音乐音量")==null && find("AI 朗读音量")==null)
                check(session.mediaPercent==systemPercent())
                if(!audio.isVolumeFixed && steps>0) {
                    try {
                        session.setMediaPercent(30)
                        check(session.mediaPercent==systemPercent())
                        audio.setStreamVolume(music,1,0)
                        check(session.mediaPercent==systemPercent())
                        check(!session.prefs.contains("level.media") && !session.prefs.contains("level.voice"))
                    } finally {
                        audio.setStreamVolume(music,oldVolume,0)
                    }
                }
            }
            click("返回","唤醒与休眠")
            capture("power")
            click("节能")
            check(session.idleMinutes==10 && session.screenMicOnly)
            click("日常陪伴","睡眠定时器","定时期间关麦","30 分钟")
            check(session.sleepRemainingMinutes==30)
            capture("timer")
            click("取消定时器","返回","暗屏与锁屏")
            check(session.sleepRemainingMinutes==0 && !session.prefs.getBoolean("lockScreen",false))
            capture("lock")
            click("返回","自定义")
            runOnMainSync {
                fun minutes(v:View): Boolean {
                    if(v is android.widget.EditText){v.setText("30");return true}
                    return v is ViewGroup && (0 until v.childCount).any { minutes(v.getChildAt(it)) }
                }
                check(minutes(screen.window.decorView))
            }
            click("保存")
            check(session.idleMinutes==30)
            click("15 分钟","返回","首页与动效","自己选","锁定并返回首页")
            capture("choose")
            capture("phone",360 to 740)
            capture("wide",742 to 396)
            click("展开家长入口")
            runOnMainSync { check(find("进入家长中心") != null && find("家长解锁")==null) }
            click("进入家长中心")
            awaitState("relocked"){find("家长解锁")!=null && find("曲库管理")==null}
            click("取消","儿歌")
            capture("library")
            click("启蒙")
            awaitState("learning landing"){find("陪我学")!=null && find("声音模仿")!=null}
            capture("learning")
            click("声音模仿")
            awaitState("read only lesson"){session.learning?.reading==true && !session.listening && !session.capturing &&
                find("读完啦")!=null && session.learning?.lesson?.topic=="duck"}
            capture("read-together")
            runOnMainSync {
                for ((w,h) in listOf(240 to 320,360 to 800,740 to 360)){
                    val preview=net.appsvc.bud.ui.child.LearningPage(screen as Home,session,Viewport(w,h,1f)).current(checkNotNull(session.learning))
                    preview.measure(View.MeasureSpec.makeMeasureSpec(w,View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(h,View.MeasureSpec.EXACTLY))
                    preview.layout(0,0,w,h)
                    for (name in listOf("读完啦","跳过","结束")){
                        val button=checkNotNull(find(name,preview))
                        check(button.width>0 && button.height>=40)
                    }
                }
            }
            click("读完啦")
            awaitState("one focused item complete"){session.learning==null && find("陪我学")!=null}
            val stats=LinkedBlockingQueue<GrowthLog.Report>()
            growth.overview { it?.let(stats::add) }
            val progress=checkNotNull(stats.poll(15,TimeUnit.SECONDS)).entries.single()
            check(progress.topic=="duck" && progress.count==1 && progress.read)
            runOnMainSync { session.prefs.edit().putBoolean(LearningPrefs.AI,true).apply() }
            click("陪我学")
            awaitState("local nursery"){session.learning?.singing==true && !session.listening}
            capture("lesson-music")
            click("跳过")
            awaitState("automatic theme"){session.learning?.lesson?.skill=="sounds" && find("读完啦")!=null}
            runOnMainSync {
                val mic=Session::class.java.getDeclaredField("listening").apply{isAccessible=true}
                val current=Session::class.java.getDeclaredField("turn").apply{isAccessible=true}
                mic.setBoolean(session,true)
                session.onInterruptKeyword(current.getLong(session))
                check(session.learning==null && session.chat.isEmpty() && !session.capturing)
                mic.setBoolean(session,false)
                session.prefs.edit().putBoolean(LearningPrefs.VOICE,true).apply()
            }
            // No key is installed. A failed lesson TTS must still offer a readable card.
            click("认识世界")
            awaitState("lesson fallback"){session.learning?.reading==true && !session.capturing}
            click("结束")
            runOnMainSync {
                session.prefs.edit().remove(LearningPrefs.AI).remove(LearningPrefs.VOICE).remove(LearningPrefs.MEMORY).apply()
            }
            click("返回")
            awaitState("library after learning"){find("本地故事")!=null}

            click("本地故事")
            awaitState("cloud hidden until authorized"){find("请家人添加内容")!=null && find("芽芽讲故事")==null}
            click("返回")
            // Missing key exercises failure with no network, no ASR and no local story file.
            session.prefs.edit().putBoolean(VoiceProfile.CLOUD,true).apply()
            runOnMainSync { session.mediaChanged() }
            click("故事")
            awaitState("cloud shelf attached"){find("芽芽讲故事")!=null}
            click("芽芽讲故事")
            awaitState("topic choices visible"){find("讲一个")!=null && find("指定主题")!=null}
            capture("topics")
            check(!session.cloudStory && !session.listening)
            click("指定主题")
            awaitState("story topic input"){find("故事主题")!=null}
            runOnMainSync { (find("故事主题") as TextView).text="小鸭第一次坐火车" }
            check(!session.cloudStory && !session.listening)
            click("开始讲")
            awaitState("cloud story failure"){session.cloudStory && !session.capturing && session.chat.contains("检查密钥")}
            click("结束故事")
            awaitState("story shelf restored"){!session.cloudStory && !session.listening && find("芽芽讲故事")!=null}
            session.prefs.edit().remove(VoiceProfile.CLOUD).apply()
            runOnMainSync { session.mediaChanged() }
            click("返回")
            runOnMainSync{session.beginChat()}
            awaitState("offline"){session.chat.contains("在线对话未开启") && !session.capturing}
            capture("dialog")
            runOnMainSync {
                for ((w,h) in listOf(240 to 320,360 to 800,740 to 360)) {
                    val preview = net.appsvc.bud.ui.child.ConversationPage(screen as Home, session,Viewport(w,h,1f)).build()
                    preview.measure(View.MeasureSpec.makeMeasureSpec(w,View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(h,View.MeasureSpec.EXACTLY))
                    preview.layout(0,0,w,h)
                    val button=checkNotNull(find("结束对话",preview))
                    check(button.width>0 && button.height>=40 && find("文字点歌",preview)==null)
                    check(find("正在聆听",preview)==null)
                    if (h==800) {
                        val bounds=android.graphics.Rect()
                        button.getDrawingRect(bounds)
                        (preview as ViewGroup).offsetDescendantRectToMyCoords(button,bounds)
                        check(bounds.bottom <= h-100)
                    }
                }
            }
            runOnMainSync{session.endChat()}

            // Inject only the engine boundary. No mic, remote API, credential or production test mode.
            val fakeMic=Session::class.java.getDeclaredField("listening").apply{isAccessible=true}
            val number=Session::class.java.getDeclaredField("turn").apply{isAccessible=true}
            val cb=Session::class.java.getDeclaredField("callback").apply{isAccessible=true}.get(session) as mobile.Callback
            val root=Home::class.java.getDeclaredField("root").apply{isAccessible=true}.get(screen) as ViewGroup
            fun emit(id:Long, type:String, payload:String="null"){
                cb.onEvent("""{"type":"$type","turn_id":$id,"payload":$payload}""")
            }
            // Exercise actual PCM startup and the local keyword callback, with no ASR text.
            val step=Session::class.java.getDeclaredField("phase").apply{isAccessible=true}
            val narration=Session::class.java.getDeclaredField("cloudStory").apply{isAccessible=true}
            val output=Session::class.java.getDeclaredField("voiceOutput").apply{isAccessible=true}.get(session) as net.appsvc.bud.voice.VoiceOutput
            fun startSpeech(story:Boolean):Long {
                runOnMainSync {
                    session.prefs.edit().putBoolean(VoiceProfile.ONLINE,true).putBoolean("buttonDuringPlayback",false).apply()
                    fakeMic.setBoolean(session,true)
                    session.beginChat()
                    narration.setBoolean(session,story)
                    step.set(session,net.appsvc.bud.voice.Phase.PROCESSING)
                    output.start(number.getLong(session),0f)
                    session.refresh?.invoke()
                }
                val old=number.getLong(session)
                emit(old,if(story)"story_line" else "brief",org.json.JSONObject.quote(if(story)"小鸭子坐上了去春天的小火车。" else "好呀，一起来听儿歌吧！"))
                cb.onPCM(old,ByteArray(6400))
                awaitState("interruptible speech"){session.speaking && find("说“你好芽芽”打断")!=null}
                return old
            }
            val talkId=startSpeech(false)
            capture("speaking")
            runOnMainSync {
                session.prefs.edit().putBoolean("buttonDuringPlayback",true).apply()
                session.onInterruptKeyword(talkId)
                check(session.speaking && number.getLong(session)==talkId)
                session.prefs.edit().putBoolean("buttonDuringPlayback",false).apply()
                session.onInterruptKeyword(talkId)
                check(session.handingOff && !session.isCurrentTurn(talkId))
                session.endChat()
            }
            Thread.sleep(250)
            awaitState("no late capture"){session.chat.isEmpty() && !session.capturing}
            val storyId=startSpeech(true)
            capture("narrating")
            runOnMainSync {
                var dismissed=false
                Reminders.signal(true){dismissed=true}
                emit(storyId,"done")
                session.onInterruptKeyword(storyId)
                session.onInterruptKeyword(storyId)
                check(dismissed && !Reminders.signaling && !session.cloudStory && session.handingOff)
                check(number.getLong(session)==storyId+1)
            }
            cb.onPCM(storyId,ByteArray(1280))
            emit(storyId,"story_line",org.json.JSONObject.quote("过期"))
            emit(storyId,"command","""{"op":"sleep","command_id":"late"}""")
            awaitState("story into live command"){session.capturing && !session.following && !session.asleep &&
                find("过期")==null && (find("我在听")!=null || find("结束对话")!=null)}
            runOnMainSync {session.endChat()}
            val offlineStory=startSpeech(true)
            runOnMainSync {
                session.prefs.edit().putBoolean(VoiceProfile.ONLINE,false).apply()
                session.onInterruptKeyword(offlineStory)
                check(!session.cloudStory && !session.capturing && session.chat.isEmpty())
                fakeMic.setBoolean(session,false)
                session.refresh?.invoke()
            }
            // A slow emulator can dim during the independent story tests.
            // Do not wait for an idle message queue on an animated launcher.
            lateinit var bud:View
            runOnMainSync {
                find("点按恢复亮度")?.performClick()
                screen.onUserInteraction()
                bud=checkNotNull(root.findViewWithTag<View>("bud-mascot"))
                session.prefs.edit().putBoolean(VoiceProfile.ONLINE,true).apply()
                fakeMic.setBoolean(session,true)
                session.beginChat()
            }
            awaitState("manual capture"){session.capturing && root.keepScreenOn && find("正在聆听")!=null}
            val running=bud.javaClass.getDeclaredField("active").apply{isAccessible=true}
            awaitState("old mascot detached"){!running.getBoolean(bud) && !bud.isAttachedToWindow}
            val emptyId=number.getLong(session)
            emit(emptyId,"empty")
            emit(emptyId,"done")
            awaitState("empty transcript ends without follow-up"){
                session.chat.isEmpty() && !session.capturing && !session.following
            }
            runOnMainSync { session.beginChat() }
            awaitState("capture after ignored input"){session.capturing}
            val id=number.getLong(session)
            emit(id,"final",org.json.JSONObject.quote("播放儿歌"))
            emit(id,"command","""{"op":"play_category","category":"kids","command_id":"local-play"}""")
            val prepared=Session::class.java.getDeclaredField("ready").apply{isAccessible=true}
            awaitState("song prepared before confirmation"){prepared.getBoolean(session) && !session.playing}
            emit(id,"brief",org.json.JSONObject.quote("好呀。"))
            awaitState("brief confirmation"){session.chat=="好呀。" && !session.playing}
            emit(id,"done")
            awaitState("play and follow"){session.playing && session.following && root.keepScreenOn && find("可直接接着说")!=null}
            emit(id,"command","""{"op":"pause","command_id":"stale"}""")
            waitForIdleSync()
            check(session.playing)
            capture("follow")
            runOnMainSync {session.endChat()}
            awaitState("player after follow"){!root.keepScreenOn && find("暗屏听")!=null && session.playing && find("等待唤醒词")!=null && find("说“你好芽芽”")!=null}
            capture("player-ready")
            click("点芽芽说话")
            runOnMainSync {
                check(session.capturing)
                val phase=Session::class.java.getDeclaredField("phase").apply{isAccessible=true}
                phase.set(session,net.appsvc.bud.voice.Phase.PROCESSING)
                session.interruptChat()
                check(session.capturing && !session.following)
                phase.set(session,net.appsvc.bud.voice.Phase.TALK)
                session.interruptChat()
                check(session.capturing)
            }
            emit(id,"command","""{"op":"sleep","command_id":"expired"}""")
            val next=number.getLong(session)
            emit(next,"final",org.json.JSONObject.quote("芽芽说话小声点"))
            emit(next,"command","""{"op":"volume","target":"voice","change":"set","percent":23,"command_id":"voice"}""")
            emit(next,"done")
            awaitState("volume and stale callbacks"){
                !session.asleep && session.following && session.mediaPercent==systemPercent() && (audio.isVolumeFixed || steps==0 || audio.getStreamVolume(music)==(steps*23+50)/100)
            }
            runOnMainSync {
                session.endChat()
                session.prefs.edit().putInt("followSeconds",0).apply()
                session.beginChat()
            }
            val stop=number.getLong(session)
            runOnMainSync {
                val version=Session::class.java.getDeclaredField("version").apply{isAccessible=true}.getLong(session)
                Session::class.java.getDeclaredField("mediaVersion").apply{isAccessible=true}.setLong(session,version)
                log.enable(true)
            }
            emit(stop,"final",org.json.JSONObject.quote("关闭儿歌"))
            emit(stop,"command","""{"op":"pause","command_id":"stop-music"}""")
            emit(stop,"done")
            awaitState("stop keeps music paused after chat"){
                !session.playing && !session.capturing && session.chat.isEmpty() && session.mediaPercent==systemPercent() && find("暗屏听")!=null
            }
            runOnMainSync {
                if(!audio.isVolumeFixed)audio.setStreamVolume(music,oldVolume,0)
                fakeMic.setBoolean(session,false)
                session.prefs.edit().remove(VoiceProfile.ONLINE).remove("followSeconds").apply()
                session.pause()
                log.enable(false)
            }
            runOnMainSync { (screen as Home).onBackPressed() }
            var historyOk=false
            runOnMainSync{log.recent{rows->historyOk=rows?.singleOrNull()?.let{it.question=="关闭儿歌" && it.response=="已暂停"}==true}}
            awaitState("completed voice action in history"){historyOk}
            runOnMainSync{check(session.playRecommended())}
            awaitState("recommend"){session.selected?.uri==uri&&session.playing&&session.chat.isEmpty()}
            runOnMainSync{session.toggleFavorite()}
            awaitState("favorite"){session.selected?.favorite==true}
            withLibrary(ctx){ db->
                check(searchText(db.songs(),"收藏 双语 磨耳朵").any{it.uri==uri})
                check(db.history().getValue(uri).plays>0)
            }
            awaitState("play"){session.playing&&session.position>200}
            click("打开播放器")
            capture("player")
            click("单曲循环")
            check(session.repeatOne)
            click("关闭单曲循环")
            awaitState("player focus"){screen.hasWindowFocus() && !screen.window.decorView.keepScreenOn}
            click("暗屏听")
            awaitState("dark screen"){find("点按恢复亮度")!=null}
            click("点按恢复亮度")
            check(!session.repeatOne)
            runOnMainSync{session.seek(6000)}
            awaitState("seek"){session.position>=5000}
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
                    db.upsert(Song(key,"小猫 第${n}集",2))
                    db.completeMetadata()
                    val story=db.songs().single{it.uri==key}
                    check(story.question.contains("小猫"))
                    val custom="我们一起拍拍小手，好吗？"
                    db.updateTags(key,"","","",question=custom)
                    check(db.songs().single{it.uri==key}.question==custom)
                    db.updateTags(key,"","","")
                    db.remove(key)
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
            check(waited>=9300){"story advanced too early $waited"}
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
            runOnMainSync{check(find("已休眠 · 麦克风已关\n点一下唤醒")!=null)}
            capture("sleep")
        }finally{
            session.prefs.edit().remove("pin").remove("baby").remove("reduceMotion").remove("quietScreen").apply()
            ctx.unbindService(conn)
            runOnMainSync{screen.finish()}
            withLibrary(ctx){db->
                db.remove(uri)
                db.clearHistory(uri)
                db.updateTags(uri,"","","")
                db.setFavorite(uri,false)
            }
            file.delete()
        }
    }
}
