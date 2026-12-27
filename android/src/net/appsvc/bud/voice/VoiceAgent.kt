package net.appsvc.bud.voice

import android.content.Context
import android.os.Handler
import android.os.Looper
import net.appsvc.bud.learning.LearningPrefs
import mobile.Callback
import mobile.Engine
import mobile.Mobile
import mobile.PlaybackGate
import org.json.JSONObject
import java.util.concurrent.Executors

/** Owns isolated chat, narration and learning sessions. Audio backpressure never blocks the main thread. */
internal class VoiceAgent(
    private val context: Context,
    private val output: VoiceOutput,
    private val current: (Long) -> Boolean,
    private val receive: (Long, String, JSONObject) -> Unit,
    private val notice: (String) -> Unit
) : Callback, PlaybackGate {
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private val prefs by lazy { context.getSharedPreferences("bud", 0) }
    private val online get() = prefs.getBoolean(VoiceProfile.ONLINE, false)
    private var chat: Engine? = null
    private var lessonEngine: Engine? = null
    private var narrator: Engine? = null
    private var band = ""
    private var completed = -1L

    private fun chatEngine(): Engine {
        val age = VoiceProfile.band(prefs)
        if (band != age) {
            chat?.close()
            chat = null
            band = age
        }
        return chat ?: VoiceProfile.open(context, this).also { chat = it }
    }

    fun wake(id: Long) {
        worker.execute {
            if (!current(id) || !online) return@execute
            runCatching {
                val agent = chatEngine()
                if (current(id) && online) agent.startWake(id, context.cacheDir.absolutePath)
            }.onFailure { dispatch(id, "wake_done", JSONObject()) }
        }
    }

    fun submit(id: Long, wav: ByteArray, canPause: Boolean, fromWake: Boolean) {
        worker.execute {
            try {
                if (!current(id) || !online) return@execute
                val agent = chatEngine()
                if (!current(id) || !online) return@execute
                agent.startSpeechTurn(id, context.cacheDir.absolutePath, canPause, fromWake)
                agent.submitWav(id, wav)
            } catch (_: Exception) {
                report(id, "请家长检查语音设置和密钥")
            } finally {
                wav.fill(0)
            }
        }
    }

    fun story(id: Long, topic: String) {
        worker.execute {
            if (!current(id)) return@execute
            runCatching {
                val agent = VoiceProfile.openStory(context, this)
                narrator = agent
                if (current(id)) agent.startStory(id, topic)
            }.onFailure { report(id, "芽芽讲故事暂时不可用，请家长检查密钥") }
        }
    }

    fun planLessons(id: Long, path: String, request: String, ai: Boolean) {
        worker.execute {
            if (!current(id)) return@execute
            if (ai && prefs.getBoolean(LearningPrefs.AI,false)) {
                val started = runCatching {
                    val engine = VoiceProfile.openPlanner(context,this)
                    lessonEngine = engine
                    if (current(id)) engine.startLessonPlan(id,path,request)
                }
                if (started.isSuccess) return@execute
            }
            runCatching {
                val plan = Mobile.planLessons(path,request)
                dispatch(id,"lesson_plan",JSONObject().put("payload",plan))
            }.onFailure { dispatch(id,"error",JSONObject()) }
        }
    }

    fun lesson(id: Long, text: String, localOnly: Boolean) {
        worker.execute {
            if (!current(id)) return@execute
            runCatching {
                check(prefs.getBoolean(LearningPrefs.VOICE,false))
                val engine = lessonEngine ?: VoiceProfile.openLesson(context,this).also { lessonEngine = it }
                if (!current(id)) return@execute
                val dir = context.cacheDir.absolutePath
                if (localOnly) engine.startCachedLessonAudio(id,dir,text)
                else engine.startLessonAudio(id,dir,text)
            }.onFailure { dispatch(id,"error",JSONObject()) }
        }
    }

    fun closeLesson() {
        worker.execute { lessonEngine?.close(); lessonEngine = null }
    }

    fun receipt(id: Long, key: String, result: String) {
        worker.execute { if (current(id)) runCatching { chat?.submitToolResult(id, key, result) } }
    }

    fun cancel(id: Long) {
        worker.execute { chat?.cancel(id); narrator?.cancel(id); lessonEngine?.cancel(id) }
    }

    fun resetChat() {
        worker.execute { chat?.close(); chat = null }
    }

    fun closeStory() {
        worker.execute { narrator?.close(); narrator = null }
    }

    fun close() {
        resetChat()
        closeStory()
        closeLesson()
        worker.shutdown()
        main.removeCallbacksAndMessages(null)
    }

    override fun awaitPlayback(id: Long): Boolean =
        current(id) && runCatching { output.awaitPlayback(id) }.getOrDefault(false) && current(id)

    override fun onPCM(id: Long, pcm: ByteArray) {
        if (!current(id)) return
        runCatching { output.write(id, pcm) }.onFailure { report(id, "暂时无法播放语音") }
    }

    private fun report(id: Long, message: String) {
        main.post { if (current(id)) notice(message) }
    }

    override fun onEvent(value: String) {
        val event = runCatching { JSONObject(value) }.getOrNull() ?: return
        val id = event.optLong("turn_id", -1)
        if (!current(id)) return
        val type = event.optString("type")
        // Set pitch synchronously before Go sends the first PCM buffer.
        if ((type == "brief" || type == "wake_reply") && event.optString("payload").endsWith("！") &&
            prefs.getBoolean(VoiceProfile.CHEERFUL, true)) output.brighten(id)
        dispatch(id, type, event)
    }

    private fun dispatch(id: Long, type: String, event: JSONObject) {
        main.post {
            if (!current(id) || completed == id) return@post
            if (type == "done" || type == "wake_done" || type == "error") completed = id
            receive(id, type, event)
        }
    }
}
