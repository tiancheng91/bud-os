package net.appsvc.bud.learning

import android.media.MediaPlayer
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import net.appsvc.bud.Session
import net.appsvc.bud.catalog.Song
import net.appsvc.bud.voice.VoiceAgent
import net.appsvc.bud.voice.VoiceOutput
import org.json.JSONArray
import org.json.JSONObject

/** One foreground activity, one current item. No periodic jobs, lookahead TTS or second recorder. */
internal class LearningRun(
    private val host: Session,
    private val voice: VoiceAgent,
    private val output: VoiceOutput,
    private val begin: () -> Long,
    private val gain: () -> Float
) {
    private val prefs = host.prefs
    private val months = LearningPrefs.months(prefs)
    private val topic = LearningPrefs.topic(prefs)
    private val memory = GrowthLog.get(host)
    private val main = Handler(Looper.getMainLooper())
    private var deadline = SystemClock.elapsedRealtime() + LearningPrefs.minutes(prefs) * 60_000L
    var familyCard: FamilyPlay.Card? = null
        private set
    var quiet = false
        private set
    val stage = LearningPrefs.stage(prefs)
    private var deck = emptyList<FamilyPlay.Card>()
    val canSwitch get() = deck.count { it.skill in enabled }>1
    private var recent = emptyList<String>()
    var revealed = false
        private set
    var count = 0
        private set
    var marked = 0
        private set
    var spread = false
        private set
    val english get() = prefs.getBoolean(LearningPrefs.skillKey("english"),false)
    var lastAction:Int? = null
        private set
    fun interact(index:Int=0) {
        val c=familyCard ?: return
        if (!active() || quiet || c.skill !in host.childSkills) return
        when (c.mode) {
            "count","take","share" -> {
                if (index !in 0 until (if(c.mode=="count")c.target else 5)) return
                val bit=1 shl index
                if (count>=c.target || marked and bit!=0) return
                marked=marked or bit
                count++
            }
            "blocks" -> when(index) {
                -1 -> if(count>0) count-- else return
                1 -> if(count<5) count++ else return
                else -> spread=!spread
            }
            else -> revealed=!revealed
        }
        lastAction=index
        host.refresh?.invoke()
    }
    fun numberLabel() = FamilyPlay.numberLabel(count,english)
    private val local get() = LearningPrefs.local(prefs)
    private val onlineRead get() = prefs.getBoolean(LearningPrefs.VOICE,false)
    val canRead get() = (local && familyCard?.extra != true) || (onlineRead && !cacheOnly)
    private var seed = SystemClock.elapsedRealtime()
    private var steps = emptyList<Lesson>()
    private var cursor = 0
    private var planning = false
    var source = "本机安排"
        private set
    private var id = -1L
    private var cacheOnly = false
    private var player: MediaPlayer? = null
    private var previousSong = ""
    private var closed = false
    private var credited = false
    private val next = Runnable { advance() }
    private val end = Runnable { if (!closed) host.endChat() }
    private val preparedTimeout = Runnable { if (player != null) skipBrokenTrack() }
    var lesson: Lesson? = null
        private set
    var line = "芽芽在选今天的内容…"
        private set
    var hint = ""
        private set
    var reading = false
        private set
    val singing get() = lesson?.skill=="nursery" &&
        player?.let { runCatching { it.isPlaying }.getOrDefault(false) } == true
    val remaining get() = ((deadline - SystemClock.elapsedRealtime() + 59999).coerceAtLeast(0) / 60000).toInt()

    val visualOnly get() = !LearningPrefs.audio(prefs) && "nursery" !in enabled

    fun start(skill: String) {
        val skills = host.childSkills
        enabled = if (skill.isBlank()) skills else skills.intersect(setOf(skill))
        if (LearningPrefs.familyMode(prefs)) {
            val current=stage ?: return end.run()
            enabled=enabled.intersect(current.weights.keys)
            deadline=SystemClock.elapsedRealtime()+current.seconds*1000L
            main.postDelayed(end,current.seconds*1000L)
            id=begin()
            planning=true
            CourseStore.disk.execute {
                val data=runCatching { CourseStore.load(host,current) }.getOrDefault(emptyList())
                main.post ready@{
                    if (!active() || !planning) return@ready
                    deck=data
                    if (deck.isEmpty()) {
                        planning=false
                        line="课程暂不可用，请检查安装包"
                        display("无法加载")
                        scheduleEnd()
                    } else if (prefs.getBoolean(LearningPrefs.MEMORY,false)) {
                        memory.overview { report ->
                            if (active() && planning) {
                                planning=false
                                if (prefs.getBoolean(LearningPrefs.MEMORY,false)) {
                                    recent=report?.entries.orEmpty().asSequence()
                                        .filter { it.topic=="family" && it.line!="扩展活动" }
                                        .flatMap { row -> List(row.count.coerceIn(0,10)) { row.line }.asSequence() }
                                        .take(10).toList()
                                }
                                chooseFamily()
                            }
                        }
                    } else {
                        planning=false
                        chooseFamily()
                    }
                }
            }
            return
        }
        main.postDelayed(end, (deadline - SystemClock.elapsedRealtime()).coerceAtLeast(0))
        if (host.songs.none { it.category == 0 }) enabled = enabled - "nursery"
        id = begin()
        if (enabled.isEmpty()) {
            line = "请家人在曲库里添加儿歌"
            display("还没有可以播放的儿歌")
            scheduleEnd()
            return
        }
        val ai = skill.isBlank() && enabled.size > 1 && prefs.getBoolean(LearningPrefs.AI,false)
        val request = JSONObject().put("months",months).put("enabled",JSONArray(enabled))
            .put("topic",topic).put("today",GrowthLog.day()).put("seed",seed)
            .put("minutes",LearningPrefs.minutes(prefs))
        planning = true
        display(if (ai) "AI 正在安排…" else "准备中…")
        voice.planLessons(id,memory.planPath,request.toString(),ai)
    }

    private var enabled = emptySet<String>()
    private fun active(): Boolean = !closed && host.isCurrentTurn(id) && !host.asleep &&
        SystemClock.elapsedRealtime() < deadline

    private fun display(message: String) {
        hint = message
        host.refresh?.invoke()
    }

    private fun schedule(ms: Long) {
        main.removeCallbacks(next)
        main.postDelayed(next, ms)
    }

    private fun chooseFamily() {
        val card = FamilyPlay.pick(stage ?: return end.run(),deck,enabled.intersect(host.childSkills),recent,familyCard)
            ?: return end.run()
        count=0
        lastAction=null
        marked=0
        spread=false
        revealed=false
        familyCard = card
        line = card.prompt
        credited = false
        quiet = false
        reading = true
        display("家长带玩")
    }

    fun showPrompt() {
        if (!active() || familyCard == null) return
        clearStep()
        id = begin()
        quiet = false
        reading = true
        display("家长带玩")
    }

    fun listen() {
        val card = familyCard ?: return
        if (!active() || card.skill !in host.childSkills) return
        clearStep()
        id = begin()
        quiet = true
        reading = !canRead
        if (reading) {
            display("放下屏幕，一起试一试")
            return
        }
        display("正在准备朗读")
        narrate(card.spokenText(english,revealed,count), !card.extra)
    }

    fun finishFamily() {
        if (!active() || familyCard == null) return
        if (reading) credit()
        end.run()
    }

    fun advance(replay: Boolean = false) {
        if (familyCard != null) {
            if (!active()) return
            if (replay) listen() else {
                clearStep()
                id = begin()
                chooseFamily()
            }
            return
        }
        if (closed || planning || steps.isEmpty()) return
        if (remaining == 0) { end.run(); return }
        clearStep()
        reading = false
        id = begin()
        if (replay && lesson != null) { play(checkNotNull(lesson), replaying = true); return }
        if (cursor >= steps.size) {
            if (topic.isNotEmpty() && steps.size == 1 && "nursery" !in enabled) {
                end.run()
                return
            }
            cursor = 0
        }
        seed++
        credited = false
        play(steps[cursor++])
    }

    private fun scheduleEnd() {
        main.postDelayed(end, 3500L)
    }

    private fun play(item: Lesson, replaying: Boolean = false) {
        if (!active()) return
        lesson = item
        reading = false
        line = item.text
        if (item.skill == "nursery") {
            val song = if (replaying) host.songs.firstOrNull { it.uri == previousSong } else
                chooseRhyme(host.songs, Lessons.topics[item.topic].orEmpty(), previousSong, seed)
            if (song == null) { skipBrokenTrack(); return }
            line = song.title
            playLocal(song)
        } else if (LearningPrefs.audio(prefs)) {
            display("准备朗读…")
            narrate(item.text,true)
        } else readTogether()
    }

    private fun narrationDone() {
        credit()
        id = begin()
        if (familyCard != null) {
            display("放下屏幕，一起试一试")
            return
        }
        display(if (lesson?.skill != "storybook") "一起说一说" else "一起听一听")
        schedule(lesson?.pauseMs?.toLong() ?: 2600L)
    }

    private var downloadFailed = false
    private fun narrate(text:String, bundled:Boolean) {
        if (!local || !bundled) {
            fallback(text)
            return
        }
        val token=id
        if (downloadFailed) return withoutPack()
        if (!CourseAudio.ready) display("正在准备离线语音包 · 首次约 3.7 MB")
        CourseAudio.load(host, text) { clip ->
            if (!active() || token != id) return@load
            if (clip == null) {
                downloadFailed = true
                withoutPack()
            } else playClip(clip, token)
        }
    }

    private fun withoutPack() {
        if (familyCard != null) {
            quiet = false
            reading = true
        } else readTogether()
        display("语音包暂不可用 · 请家人读，下次进入会重试")
    }

    private fun playClip(clip: CourseAudio.Clip, token: Long) {
        val p=runCatching { MediaPlayer() }.getOrNull() ?: return withoutPack()
        player=p
        fun current() = player===p && token==id && active()
        fun failed() {
            if (!current()) return
            releaseTrack()
            withoutPack()
        }
        val timeout=Runnable { failed() }
        speechTimeout=timeout
        p.setOnErrorListener { _,_,_ -> failed(); true }
        p.setOnPreparedListener {
            if (current()) {
                main.removeCallbacks(timeout)
                runCatching {
                    volume()
                    p.start()
                    host.lessonSpeaking(token)
                    display("正在离线朗读")
                }.onFailure { failed() }
            }
        }
        p.setOnCompletionListener {
            if (current()) {
                releaseTrack()
                narrationDone()
            }
        }
        main.postDelayed(timeout,6000L)
        runCatching {
            clip.file.inputStream().use { p.setDataSource(it.fd, clip.start, clip.size) }
            p.prepareAsync()
        }.onFailure { failed() }
    }

    private fun fallback(text:String) {
        if (onlineRead) {
            output.start(id,gain())
            voice.lesson(id,text,cacheOnly)
        } else if (familyCard != null) {
            quiet=false
            reading=true
            display("请家人读提示")
        } else readTogether()
    }

    private fun readTogether() {
        if (visualOnly && !host.canShowCard) { end.run(); return }
        reading = true
        display(if (cacheOnly) "语音暂不可用 · 亲子共读" else "亲子共读 · 可以读给宝宝听")
        // A displayed card by itself is never evidence that the baby heard it.
        schedule((line.length * 390L).coerceIn(8500L,35000L))
    }

    fun readAloud() {
        if (!active() || !reading) return
        credit()
        advance()
    }

    private fun credit() {
        familyCard?.let {
            if (!credited) {
                credited = true
                memory.record(it,reading)
            }
            return
        }
        val item = lesson ?: return
        if (credited) return
        credited = true
        if (prefs.getBoolean(LearningPrefs.MEMORY,false)) memory.record(item, reading, line)
    }

    fun event(type: String, payload: String = "") {
        if (!active()) return
        if (planning) {
            planning = false
            val plan = runCatching { JSONObject(payload) }.getOrNull()
            if (type == "lesson_plan" && plan != null) {
                steps = Lessons.steps(plan)
                if (plan.optBoolean("ai")) source = "AI 安排"
            }
            if (steps.isEmpty()) {
                line = "暂时没能安排好，请稍后再试"
                display("本次陪伴已结束")
                scheduleEnd()
            } else advance()
            return
        }
        when (type) {
            "done" -> {
                val token = id
                val delay = runCatching { output.finish(id) }.getOrDefault(0L)
                if (delay <= 0) { event("error"); return }
                main.postDelayed({
                    if (!active() || token != id) return@postDelayed
                    output.stop()
                    narrationDone()
                }, delay)
            }
            "error" -> {
                output.stop()
                id = begin()
                // Stop requesting synthesis for this session, but still try cached cards.
                cacheOnly = true
                if (familyCard != null) {
                    quiet = false
                    reading = true
                    display("朗读不可用，请家人读提示")
                } else readTogether()
            }
        }
    }

    private fun playLocal(song: Song) {
        previousSong = song.uri
        val p = MediaPlayer()
        player = p
        display("本地儿歌")
        p.setOnPreparedListener {
            if (active() && player === p) {
                main.removeCallbacks(preparedTimeout)
                runCatching {
                    volume()
                    p.start()
                    net.appsvc.bud.voice.UsageLog.get(host).started(song.category, song.uri)
                    host.metrics.track(song.category)
                    display("正在播放儿歌")
                    // Leave time for the spoken activities even with a long local compilation.
                    if (enabled.size > 1) schedule(75_000L)
                }.onFailure { skipBrokenTrack() }
            }
        }
        p.setOnCompletionListener {
            if (active() && player === p) {
                credit()
                releaseTrack()
                schedule(800)
            }
        }
        p.setOnErrorListener { _,_,_ -> if (player === p) skipBrokenTrack(); true }
        main.postDelayed(preparedTimeout, 6000)
        runCatching {
            val uri = Uri.parse(song.uri)
            require(uri.scheme == "content" || uri.scheme == "file")
            p.setDataSource(host,uri)
            p.prepareAsync()
        }.onFailure { skipBrokenTrack() }
    }

    private fun skipBrokenTrack() {
        releaseTrack()
        lesson = null
        enabled = enabled - "nursery"
        cursor = steps.take(cursor).count { it.skill != "nursery" }
        steps = steps.filterNot { it.skill == "nursery" }
        line = "这首儿歌暂时放不了"
        display("请家人检查本地曲库")
        if (steps.isEmpty()) scheduleEnd() else schedule(1500)
    }

    fun volume() {
        val v = gain()
        player?.setVolume(v,v)
    }
    private var speechTimeout:Runnable?=null
    private fun releaseTrack() {
        speechTimeout?.let { main.removeCallbacks(it) }
        speechTimeout=null
        main.removeCallbacks(preparedTimeout)
        player?.release()
        player = null
    }
    private fun clearStep() {
        main.removeCallbacks(next)
        releaseTrack()
        output.stop()
        if (id >= 0) voice.cancel(id)
    }
    fun pauseStep():Boolean {
        if(closed || planning || (familyCard==null && lesson==null))return false
        main.removeCallbacksAndMessages(null)
        clearStep()
        return true
    }
    fun resumeStep(){
        main.postDelayed(end,(deadline-SystemClock.elapsedRealtime()).coerceAtLeast(0))
        if(familyCard!=null){
            id=begin()
            showPrompt()
        } else advance(replay=true)
    }
    fun close() {
        if (closed) return
        closed = true
        main.removeCallbacksAndMessages(null)
        clearStep()
        voice.closeLesson()
    }
}
