package net.appsvc.bud.learning

import android.content.Context
import android.os.Handler
import android.os.Looper
import mobile.Mobile
import org.json.JSONArray
import org.json.JSONObject
import java.util.TimeZone
import java.util.concurrent.Executors

/** Serializes device completion events and UI requests. Go owns the journal and retention policy. */
internal class GrowthLog private constructor(context: Context) {
    companion object {
        @Volatile private var instance: GrowthLog? = null
        fun get(context: Context) = instance ?: synchronized(this) {
            instance ?: GrowthLog(context.applicationContext).also { instance = it }
        }
        fun day(): Long {
            val now = System.currentTimeMillis()
            return (now + TimeZone.getDefault().getOffset(now)) / 86_400_000L
        }
    }
    data class Entry(val day: Long, val topic: String, val skill: String, val line: String,
                     val read: Boolean, val count: Int)
    data class Report(val today: Long, val entries: List<Entry>)

    private val prefs = context.getSharedPreferences("bud", Context.MODE_PRIVATE)
    private val enabled get() = prefs.getBoolean(LearningPrefs.MEMORY, false)
    private val path = context.getDatabasePath("growth.db").absolutePath
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    val planPath get() = if (enabled) path else ""

    fun record(item: Lesson, manual: Boolean, line: String = item.text) {
        record(item.topic,item.skill,manual,line)
    }

    fun record(card:FamilyPlay.Card, manual:Boolean) {
        record("family",card.skill,manual,card.recordTitle)
    }

    private fun record(topic:String,skill:String,manual:Boolean,line:String) {
        if (!enabled) return
        val today = day()
        io.execute {
            if (enabled) runCatching {
                val entry = JSONObject().put("day",today).put("topic",topic).put("skill",skill)
                    .put("manual",manual).put("line",line)
                Mobile.recordLesson(path,entry.toString())
            }
        }
    }
    fun overview(callback: (Report?) -> Unit) {
        io.execute {
            val result = runCatching {
                val today = day()
                val rows = JSONArray(Mobile.recentLessons(path,today))
                Report(today,(0 until rows.length()).map {
                    val v = rows.getJSONObject(it)
                    Entry(v.getLong("day"),v.getString("topic"),v.getString("skill"),
                        v.getString("line"),v.getBoolean("manual"),v.getInt("count"))
                })
            }.getOrNull()
            main.post { callback(result) }
        }
    }
    fun clear(callback: (Boolean) -> Unit) {
        io.execute {
            val ok = runCatching { Mobile.clearLessons(path) }.isSuccess
            main.post { callback(ok) }
        }
    }
}
