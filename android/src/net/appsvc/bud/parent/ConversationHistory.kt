package net.appsvc.bud.parent

import android.content.Context
import android.os.Handler
import mobile.HistoryStore
import mobile.Mobile
import org.json.JSONArray
import java.util.concurrent.Executor

internal data class ConversationEntry(val at: Long, val question: String, val response: String)

/** Android controls consent and Keystore encryption. Go sees only sealed turns. */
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
    private fun database(): HistoryStore = store ?: Mobile.openHistoryStore(
        app.getDatabasePath("dialogue.db").absolutePath
    ).also { store = it }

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
        io.execute {
            runCatching {
                val bytes = JSONArray().put(at).put(first.second).put(response).toString().toByteArray()
                val blob = try { cipher.seal(bytes) } finally { bytes.fill(0) }
                database().append(blob)
            }.onFailure { failed = true }
        }
    }

    fun recent(callback: (List<ConversationEntry>?) -> Unit) {
        val token = generation
        io.execute {
            val result = runCatching {
                val rows = database().recent()
                List(rows.size()) { index ->
                    val bytes = cipher.open(rows.at(index))
                    try {
                        val a = JSONArray(String(bytes, Charsets.UTF_8))
                        ConversationEntry(a.getLong(0), a.getString(1), a.getString(2))
                    } finally { bytes.fill(0) }
                }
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
