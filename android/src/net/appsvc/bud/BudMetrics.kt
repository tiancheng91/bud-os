package net.appsvc.bud

import android.content.Context
import android.content.Intent
import android.database.sqlite.SQLiteDatabase
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import net.appsvc.bud.voice.VoiceProfile
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executors

/** Main-thread inputs. One process-wide writer owns the outbox, including during service restarts. */
internal class BudMetrics(private val s: Session) {
    companion object {
        private const val ID = "metrics.install"
        private const val PERIOD = 5 * 60_000L
        private const val TTL = 72 * 3600_000L
        private val writer = Executors.newSingleThreadExecutor()
        private var launched = false
        @Volatile private var request: HttpURLConnection? = null
        private val media = listOf("rhyme", "music", "story")
    }

    private val app = s.applicationContext
    private val prefs = s.prefs
    private val main = Handler(Looper.getMainLooper())
    private val variant = s.device.id
    private val version by lazy { app.packageManager.getPackageInfo(app.packageName, 0).versionName.orEmpty() }
    private val cid get() = prefs.getString(ID, null)
    val enabled get() = cid != null
    private var activeDay = ""
    private var checkDayAt = 0L
    private var wakeAt: Long? = null
    private var pending = false
    @Volatile private var closed = false
    private val flush = Runnable {
        pending = false
        if (!closed && !s.asleep) enqueue(emptyMap())
    }

    fun consent(on: Boolean) {
        if (on == enabled) return
        activeDay = ""
        checkDayAt = 0L
        wakeAt = null
        main.removeCallbacks(flush)
        pending = false
        if (!on) {
            prefs.edit().remove(ID).remove("metrics.try").remove("metrics.day").remove("metrics.version").apply()
            val old = request
            if (old != null) Thread { runCatching { old.disconnect() } }.start()
            writer.execute { runCatching { app.deleteDatabase("bud_metrics.db") } }
            return
        }
        prefs.edit().putString(ID, UUID.randomUUID().toString()).apply()
        start()
    }

    fun start() {
        if (!enabled || launched) return
        launched = true
        enqueue(mapOf("start" to 1L))
    }

    private fun date() = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())

    fun interact() {
        if (!enabled || closed) return
        val now = SystemClock.elapsedRealtime()
        if (now < checkDayAt) return
        checkDayAt = now + 1000
        val today = date()
        if (activeDay == today) return
        activeDay = today
        if (prefs.getString("metrics.day", null) == today) {
            enqueue(emptyMap())
            return
        }
        prefs.edit().putString("metrics.day", today).apply()
        enqueue(mapOf("active" to 1L), daily = true)
    }

    fun wake() {
        if (!enabled) return
        wakeAt = SystemClock.elapsedRealtime()
        count("wakeup")
    }
    fun speech() {
        if (!enabled) return
        interact()
        val since = wakeAt
        wakeAt = null
        if (since != null && SystemClock.elapsedRealtime() - since <= 15_000) count("wake_valid")
    }
    fun key() { wakeAt = null; interact(); count("talk_key") }
    fun track(category: Int) { media.getOrNull(category)?.let { count(it) } }
    fun count(name: String, amount: Long = 1) {
        if (enabled && amount > 0) enqueue(mapOf(name to amount))
    }
    fun close() { closed = true; main.removeCallbacks(flush) }

    private fun enqueue(values: Map<String,Long>, daily: Boolean = false) {
        val id = cid ?: return
        if (closed) return
        if (!pending && values.isNotEmpty()) {
            pending = true
            main.postDelayed(flush, PERIOD)
        }
        val at = System.currentTimeMillis()
        val songs = if (daily) s.songs.count { it.category == 1 } else 0
        writer.execute {
            if (id != cid) return@execute
            runCatching {
                app.openOrCreateDatabase("bud_metrics.db", Context.MODE_PRIVATE, null).use { db ->
                    db.execSQL("CREATE TABLE IF NOT EXISTS q(owner TEXT, day TEXT, ver TEXT, name TEXT, n INTEGER, at INTEGER, PRIMARY KEY(owner,day,ver,name))")
                    val events = values.toMutableMap()
                    val last = prefs.getString("metrics.version", null)
                    if (last == null) events["install"] = 1L
                    else if (last != version) events["upgrade"] = 1L
                    if (daily) {
                        if (prefs.getBoolean(VoiceProfile.ONLINE,false) &&
                            app.getSharedPreferences("bud_credentials",0).contains("sealed")) events["ai_enabled"] = 1L
                        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                        if (runCatching { home.resolveActivity(app.packageManager)?.packageName }.getOrNull() == app.packageName)
                            events["default_home"] = 1L
                        val band = when(songs) { 0 -> "empty"; in 1..49 -> "small"; in 50..499 -> "medium"; else -> "large" }
                        events["library_$band"] = 1L
                    }
                    val day = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date(at))
                    db.beginTransaction()
                    try {
                        db.execSQL("DELETE FROM q WHERE owner<>? OR at<=?", arrayOf(id, at-TTL))
                        for ((name,n) in events) {
                            val key = arrayOf(id,day,version,name)
                            db.execSQL("INSERT OR IGNORE INTO q VALUES(?,?,?,?,0,?)",arrayOf(*key,at))
                            db.execSQL("UPDATE q SET n=n+? WHERE owner=? AND day=? AND ver=? AND name=?",arrayOf(n,*key))
                        }
                        db.setTransactionSuccessful()
                    } finally { db.endTransaction() }
                    if (cid != id) return@use
                    if (last != version) prefs.edit().putString("metrics.version",version).apply()
                    val elapsed = at - prefs.getLong("metrics.try",0L)
                    if (daily || last == null || elapsed !in 0L until PERIOD) drain(db,id,at)
                }
            }
        }
    }

    private fun drain(db: SQLiteDatabase, id: String, now: Long) {
        if (closed || s.asleep || id != cid) return
        val cm = app.getSystemService(ConnectivityManager::class.java)
        if (cm.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) != true) return
        prefs.edit().putLong("metrics.try", now).apply()
        // Use the tested web gateway. One hit per counter, never one per play or speech fragment.
        db.rawQuery("SELECT rowid,day,ver,name,n,at FROM q ORDER BY at,rowid LIMIT 60",null).use { rows ->
            val sent = mutableListOf<Long>()
            while (rows.moveToNext()) {
                if (closed || s.asleep || cid != id) break
                val ver = rows.getString(2)
                val name = rows.getString(3)
                val n = rows.getLong(4)
                val value: Any = if (name=="minutes") n / 60000.0 else n
                val channel = if ("-test." in ver) "test" else "release"
                val uri = Uri.parse("https://cdn.appsvc.net/metrics/g/collect").buildUpon()
                fun param(key:String, v:Any) { uri.appendQueryParameter(key,v.toString()) }
                param("v",2); param("tid","G-2G6DLNNFEE"); param("cid",id); param("npa",1)
                param("en","budos_$name"); param("epn.value",value); param("ep.project","bud_os")
                param("ep.activity_day",rows.getString(1)); param("ep.variant",variant)
                param("ep.channel",channel); param("ep.app_version",ver)
                param("ep.brand",Build.BRAND); param("ep.model",Build.MODEL)
                param("ep.manufacturer",Build.MANUFACTURER); param("ep.android_version",Build.VERSION.RELEASE)
                param("dt","${Build.BRAND} ${Build.MODEL} · Android ${Build.VERSION.RELEASE}")
                param("dl","https://cdn.appsvc.net/bud-os/$variant/$channel/$ver")
                param("_qt",(now-rows.getLong(5)).coerceAtLeast(0))
                param("_p",System.currentTimeMillis())
                val conn = URL(uri.build().toString()).openConnection() as HttpURLConnection
                request = conn
                val success = try {
                    conn.connectTimeout = 3000
                    conn.readTimeout = 3000
                    conn.useCaches = false
                    conn.instanceFollowRedirects = false
                    conn.setRequestProperty("User-Agent","BudOS/$ver (Android)")
                    id == cid && runCatching { conn.responseCode == 204 }.getOrDefault(false)
                } finally { request = null; conn.disconnect() }
                if (!success) break
                sent.add(rows.getLong(0))
            }
            if (sent.isNotEmpty()) db.execSQL("DELETE FROM q WHERE rowid IN (${sent.joinToString()})")
        }
    }
}
