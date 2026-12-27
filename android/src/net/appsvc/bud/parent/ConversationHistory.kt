package net.appsvc.bud.parent

import android.content.Context
import android.os.Handler
import mobile.HistoryStore
import mobile.Mobile
import org.json.JSONArray
import java.util.concurrent.Executor
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

internal data class ConversationEntry(val at: Long, val question: String, val response: String)

internal data class ConversationPageData(val turns: List<ConversationEntry>, val next: Long)

/** Only ciphertext and local calendar days cross the SQLite boundary. */
internal class ConversationHistory(context: Context, private val io: Executor, private val main: Handler) {
    private val prefs = context.getSharedPreferences("bud", 0)
    private val cipher = DeviceCipher("net.appsvc.bud.conversations.v1")
    private val app = context.applicationContext
    val enabled get() = prefs.getBoolean("retainDialogue", false)
    @Volatile var failed = false
        private set
    private var generation = 0L
    private var pending: Pair<Long, String>? = null

    // Session's serial I/O executor owns the handle, including its final close.
    private var store: HistoryStore? = null
    private val path get() = app.getDatabasePath("dialogue.db")
    private fun day(at: Long = System.currentTimeMillis()) =
        SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(at))

    private fun decode(blob: ByteArray): ConversationEntry {
        val bytes = cipher.open(blob)
        return try {
            val a = JSONArray(String(bytes, Charsets.UTF_8))
            ConversationEntry(a.getLong(0), a.getString(1), a.getString(2))
        } finally { bytes.fill(0) }
    }

    private fun database(): HistoryStore = store ?: Mobile.openHistoryStore(path.absolutePath).also { db ->
        store = db
        // Old rows contain their own encrypted timestamp. Never renew their age on upgrade.
        val pendingRows = db.legacy()
        for (i in 0 until pendingRows.size()) {
            runCatching {
                db.setDay(pendingRows.rowId(i), day(decode(pendingRows.at(i)).at))
            }.onFailure { failed = true }
        }
    }

    // No wake lock or alarm. On a sleeping device the next session also runs this.
    private val cleanup = object : Runnable {
        override fun run() {
            io.execute {
                runCatching { if (path.exists()) database().prune(day()) }.onFailure { failed = true }
            }
            val midnight = Calendar.getInstance().apply {
                add(Calendar.DATE,1)
                set(Calendar.HOUR_OF_DAY,0)
                set(Calendar.MINUTE,0)
                set(Calendar.SECOND,0)
                set(Calendar.MILLISECOND,0)
            }
            main.postDelayed(this, (midnight.timeInMillis - System.currentTimeMillis()).coerceAtLeast(1000L))
        }
    }

    fun startCleanup() = cleanup.run()
    fun stopCleanup() = main.removeCallbacks(cleanup)

    fun close() {
        val current = store ?: return
        store = null
        runCatching { current.close() }.onFailure { failed = true }
    }

    fun enable(value: Boolean) {
        pending = null
        prefs.edit().putBoolean("retainDialogue", value).apply()
    }

    fun cancel() { pending = null }

    fun begin(id: Long, question: String) {
        pending = if (enabled && question.isNotBlank()) id to question else null
    }

    fun finish(id: Long, response: String) {
        val first = pending ?: return
        if (first.first != id) return
        pending = null
        if (!enabled || response.isBlank()) return
        val at = System.currentTimeMillis()
        val date = day(at)
        io.execute {
            runCatching {
                val bytes = JSONArray().put(at).put(first.second).put(response).toString().toByteArray()
                val blob = try { cipher.seal(bytes) } finally { bytes.fill(0) }
                database().append(date, blob)
            }.onFailure { failed = true }
        }
    }

    fun page(date: String, before: Long, callback: (ConversationPageData?) -> Unit) {
        val token = generation
        io.execute {
            val result = runCatching {
                val rows = database().page(day(), date, before)
                val turns = buildList<ConversationEntry> {
                    for (i in 0 until minOf(20, rows.size())) {
                        runCatching { decode(rows.at(i)) }.onSuccess { add(it) }.onFailure { failed = true }
                    }
                }
                ConversationPageData(turns, if (rows.size() > 20) rows.rowId(19) else 0L)
            }.getOrNull()
            main.post { if (token == generation) callback(result) }
        }
    }

    fun clear(callback: (Boolean) -> Unit) {
        generation++
        pending = null
        io.execute {
            val ok = runCatching {
                database().clear()
                cipher.clear()
                failed = false
            }.isSuccess
            main.post { callback(ok) }
        }
    }
}
