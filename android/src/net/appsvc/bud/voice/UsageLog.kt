package net.appsvc.bud.voice

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.os.Handler
import android.os.Looper
import mobile.UsageSink
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.Executors

/** One aggregate per local day. No device ID, content, credentials or request logs. */
internal class UsageLog private constructor(context: Context) :
    SQLiteOpenHelper(context, "usage.db", null, 2), UsageSink {
    companion object {
        @Volatile private var instance: UsageLog? = null
        fun get(context: Context) = instance ?: synchronized(this) {
            instance ?: UsageLog(context.applicationContext).also { instance = it }
        }
    }

    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private var pruned = ""

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE daily(day TEXT PRIMARY KEY, turns INTEGER DEFAULT 0,
            stories INTEGER DEFAULT 0, seconds INTEGER DEFAULT 0, characters INTEGER DEFAULT 0,
            uncached INTEGER DEFAULT 0, cached INTEGER DEFAULT 0, output INTEGER DEFAULT 0,
            missing INTEGER DEFAULT 0, audio_ms INTEGER DEFAULT 0, prior_seconds INTEGER DEFAULT 0)""")
    }
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE daily ADD COLUMN audio_ms INTEGER DEFAULT 0")
            db.execSQL("ALTER TABLE daily ADD COLUMN prior_seconds INTEGER DEFAULT 0")
            db.execSQL("UPDATE daily SET prior_seconds=seconds")
        }
    }

    private fun day(now: Long, ago: Int): String {
        val time = Calendar.getInstance().apply {
            timeInMillis = now
            add(Calendar.DATE, -ago)
        }
        return SimpleDateFormat("yyyy-MM-dd", Locale.US).format(time.time)
    }

    private fun database(now: Long): SQLiteDatabase {
        val db = writableDatabase
        val today = day(now, 0)
        if (pruned != today) {
            db.delete("daily", "day < ?", arrayOf(day(now, 29)))
            pruned = today
        }
        return db
    }

    override fun onUsage(kind: String, units: Long, cached: Long, output: Long) {
        val field = when (kind) {
            "turn" -> "turns"
            "story" -> "stories"
            "tts" -> "characters"
            "asr_ms" -> "audio_ms"
            "llm" -> "uncached"
            "missing" -> "missing"
            else -> return
        }
        if (units < 0 || cached < 0 || output < 0) return
        val now = System.currentTimeMillis()
        io.execute {
            // Storage errors must not block or repeat a paid request.
            runCatching {
                val db = database(now)
                val date = day(now, 0)
                db.execSQL("INSERT OR IGNORE INTO daily(day) VALUES (?)", arrayOf(date))
                if (field == "audio_ms") {
                    // Round each successful request separately, not the daily sum.
                    db.execSQL("UPDATE daily SET audio_ms=audio_ms+?, seconds=seconds+? WHERE day=?",
                        arrayOf<Any>(units, Usage.billedSeconds(units), date))
                } else {
                    db.execSQL("UPDATE daily SET $field=$field+?, cached=cached+?, output=output+? WHERE day=?",
                        arrayOf<Any>(units, cached, output, date))
                }
            }
        }
    }

    fun recent(callback: (List<Pair<String, Usage>>?) -> Unit) {
        io.execute {
            val result = runCatching {
                val now = System.currentTimeMillis()
                val rows = mutableMapOf<String, Usage>()
                database(now).rawQuery("""SELECT day,turns,stories,seconds,characters,uncached,cached,output,missing,audio_ms,prior_seconds
                    FROM daily ORDER BY day DESC LIMIT 30""", null).use { c ->
                    while (c.moveToNext()) rows[c.getString(0)] = Usage(c.getLong(1), c.getLong(2),
                        c.getLong(3), c.getLong(4), c.getLong(5), c.getLong(6), c.getLong(7), c.getLong(8),
                        c.getLong(9), c.getLong(10))
                }
                List(30) { day(now, it).let { date -> date to (rows[date] ?: Usage()) } }
            }.getOrNull()
            main.post { callback(result) }
        }
    }
}
