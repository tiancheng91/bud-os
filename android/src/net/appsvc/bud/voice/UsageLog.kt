package net.appsvc.bud.voice

import android.content.Context
import android.os.Handler
import android.os.Looper
import mobile.Mobile
import mobile.UsageSink
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.Executors

/** Device-local dates and background JNI calls. Go owns the daily counters. */
internal class UsageLog private constructor(context: Context) : UsageSink {
    companion object {
        @Volatile private var instance: UsageLog? = null
        fun get(context: Context) = instance ?: synchronized(this) {
            instance ?: UsageLog(context.applicationContext).also { instance = it }
        }
    }

    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val store by lazy(LazyThreadSafetyMode.NONE) {
        Mobile.openUsageStore(context.getDatabasePath("usage.db").absolutePath)
    }

    // Both the formatter and the database are confined to the IO worker.
    private val calendar by lazy(LazyThreadSafetyMode.NONE) { SimpleDateFormat("yyyy-MM-dd", Locale.US) }
    private fun day(at: Long, zone: TimeZone): String {
        calendar.timeZone = zone
        return calendar.format(Date(at))
    }

    override fun onUsage(kind: String, units: Long, cached: Long, output: Long) {
        val at = System.currentTimeMillis()
        val zone = TimeZone.getDefault()
        io.execute {
            // A storage error must never block or repeat a paid request.
            runCatching { store.add(day(at, zone), kind, units, cached, output) }
        }
    }

    fun activeTime(at: Long, ms: Long) {
        val zone = TimeZone.getDefault()
        io.execute {
            runCatching {
                splitHours(at, ms, zone) { start, hour, duration ->
                    store.addTime(day(start, zone), hour.toLong(), duration)
                }
            }
        }
    }

    fun started(category: Int, uri: String) {
        if (category !in 0..1) return
        val at = System.currentTimeMillis()
        val zone = TimeZone.getDefault()
        io.execute { runCatching { store.startTrack(day(at, zone), category.toLong(), uri) } }
    }

    fun activity(date: String, callback: (ActivityDay?) -> Unit) {
        io.execute {
            val result = runCatching {
                val row = JSONObject(store.activity(date))
                fun values(key: String, size: Int): LongArray {
                    val a = row.getJSONArray(key)
                    return LongArray(size) { a.getLong(it) }
                }
                ActivityDay(values("Hours",24), values("Tracks",2), values("Plays",2))
            }.getOrNull()
            main.post { callback(result) }
        }
    }

    fun recent(through: String, callback: (List<Pair<String, Usage>>?) -> Unit) {
        io.execute {
            val result = runCatching {
                val rows = JSONArray(store.recent(through))
                List(rows.length()) { index ->
                    val row = rows.getJSONObject(index)
                    row.getString("day") to Usage(
                        turns = row.getLong("turns"), stories = row.getLong("stories"),
                        seconds = row.getLong("seconds"), characters = row.getLong("characters"),
                        uncached = row.getLong("uncached"), cached = row.getLong("cached"),
                        output = row.getLong("output"), missing = row.getLong("missing"),
                        audioMs = row.getLong("audio_ms"), priorSeconds = row.getLong("prior_seconds")
                    )
                }
            }.getOrNull()
            main.post { callback(result) }
        }
    }
}

internal data class ActivityDay(val hours: LongArray, val tracks: LongArray, val plays: LongArray)
