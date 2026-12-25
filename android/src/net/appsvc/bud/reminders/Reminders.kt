package net.appsvc.bud.reminders

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Base64
import mobile.Callback
import mobile.Mobile
import org.json.JSONArray
import net.appsvc.bud.parent.DeviceCipher
import net.appsvc.bud.voice.Skill
import net.appsvc.bud.voice.VoiceProfile
import org.json.JSONObject
import java.io.File
import java.io.DataInputStream
import java.text.SimpleDateFormat
import java.util.*
import java.util.concurrent.Executors

/** Serialized ledger. Android receives opaque IDs only. No running timer service. */
internal object Reminders {
    internal val io = Executors.newSingleThreadExecutor()
    private val synthesis = Executors.newSingleThreadExecutor()
    val main = Handler(Looper.getMainLooper())
    var listener: ((Boolean) -> Unit)? = null
    var signaling = false
        private set
    private var stopPlayback: (() -> Unit)? = null
    fun dismissPlayback() {
        if (!signaling) return
        stopPlayback?.invoke()
        signal(false)
    }
    fun signal(active: Boolean, stop: (() -> Unit)? = null) {
        stopPlayback = stop
        signaling = active
        listener?.invoke(active)
    }
    private val cipher = DeviceCipher("net.appsvc.bud.reminders.v1")
    private fun settings(c: Context) = c.getSharedPreferences("bud",0)
    private fun ledger(c: Context) = c.getSharedPreferences("reminders",0)
    private fun clip(c: Context, id: String) = File(c.noBackupFilesDir, "alarm-$id")
    private fun manager(c: Context) = c.getSystemService(AlarmManager::class.java)
    fun exact(c: Context) = Build.VERSION.SDK_INT < 31 || manager(c).canScheduleExactAlarms()
    private fun pending(c: Context, id: String) = PendingIntent.getBroadcast(c, 0,
        Intent(c, ReminderReceiver::class.java).setData(Uri.parse("budos://reminder/$id")),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    internal data class Task(val id: String, val due: Long, val note: String) {
        fun title() = SimpleDateFormat("M月d日 HH:mm",Locale.CHINA).format(Date(due)) + " " + note.ifEmpty { "倒计时" }
    }
    private fun entries(c: Context) = ledger(c).all.mapNotNull { (id, raw) ->
        runCatching {
            val fields = (raw as String).split('|',limit=2)
            val note = if (fields[1].isEmpty()) "" else String(cipher.open(Base64.decode(fields[1],Base64.NO_WRAP)))
            Task(id,fields[0].toLong(),note)
        }.getOrElse { remove(c,id); null }
    }.sortedBy { it.due }

    private fun register(c: Context, task: Task): Boolean {
        val intent = pending(c,task.id)
        if (exact(c)) try {
            manager(c).setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,task.due,intent)
            return true
        } catch (_: SecurityException) { /* permission just changed */ }
        manager(c).setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,task.due,intent)
        return false
    }

    private fun remove(c: Context, id: String) {
        ledger(c).edit().remove(id).commit()
        clip(c,id).delete()
        clip(c,"$id.part").delete()
        manager(c).cancel(pending(c,id))
    }

    fun restore(c: Context, done: () -> Unit = {}) {
        io.execute {
            try {
                val now = System.currentTimeMillis()
                for (task in entries(c)) {
                    if (!Skill.REMINDER.enabled(settings(c)) || task.due < now - 3600000) remove(c,task.id)
                    else runCatching { register(c,task) }
                }
            } finally { done() }
        }
    }

    fun list(c: Context, callback: (List<Task>) -> Unit) {
        io.execute {
            val items = entries(c)
            main.post { callback(items) }
        }
    }

    fun cancel(c: Context, id: String?, done: () -> Unit) {
        io.execute {
            entries(c).filter { id == null || it.id == id }.forEach { remove(c,it.id) }
            main.post { done() }
        }
    }

    fun command(c: Context, data: JSONObject, current: () -> Boolean, reply: (String) -> Unit) {
        io.execute {
            if (!current()) return@execute
            val answer = runCatching { execute(c,data,current) }.getOrDefault("提醒没有设置成功。")
            main.post { if (current()) reply(answer) }
        }
    }

    private fun execute(c: Context, data: JSONObject, current: () -> Boolean): String {
        val op = data.getString("op")
        if (op == "date_now" || op == "time_now") {
            if (!Skill.CLOCK.enabled(settings(c))) return "报时还没开启。"
            return SimpleDateFormat(if(op == "date_now") "今天M月d日，EEEE。" else "现在H点mm分。",Locale.CHINA).format(Date())
        }
        if (!Skill.REMINDER.enabled(settings(c))) return "定时提醒还没开启。"
        val note = data.optString("note").trim()
        require(note.none { it.isISOControl() })
        val tasks = JSONArray()
        for (entry in entries(c)) {
            tasks.put(JSONObject().put("id",entry.id).put("due",entry.due).put("note",entry.note))
        }
        val now = System.currentTimeMillis()
        val zone = TimeZone.getDefault()
        val plan = JSONObject(Mobile.planReminder(data.toString(), tasks.toString(), zone.id,
            zone.getOffset(now) / 1000L, now))
        val reply = plan.getString("reply")
        if (!current() || !Skill.REMINDER.enabled(settings(c))) return "操作已取消。"
        if (plan.has("cancel")) remove(c,plan.getString("cancel"))
        if (!plan.has("due")) return reply
        val due = plan.getLong("due")
        val task = Task(UUID.randomUUID().toString(),due,note)
        val sealed = if (note.isEmpty()) "" else Base64.encodeToString(cipher.seal(note.toByteArray()),Base64.NO_WRAP)
        if (!current() || !Skill.REMINDER.enabled(settings(c))) return "操作已取消。"
        check(ledger(c).edit().putString(task.id,"$due|$sealed").commit())
        val exact = try { register(c,task) } catch (e: Exception) { remove(c,task.id); throw e }
        if (settings(c).getBoolean(VoiceProfile.ONLINE,false)) prepareAudio(c,task)
        return if (exact) reply else "提醒设好啦，系统可能会延迟。"
    }

    private fun prepareAudio(c: Context, task: Task) {
        synthesis.execute {
            fun allowed() = settings(c).getBoolean(VoiceProfile.ONLINE,false) &&
                Skill.REMINDER.enabled(settings(c)) && ledger(c).contains(task.id) && task.due > System.currentTimeMillis()
            if (!allowed()) return@execute
            runCatching {
                val agent = VoiceProfile.open(c, object : Callback {
                    override fun onEvent(value: String) {}
                    override fun onPCM(id: Long, pcm: ByteArray) {}
                })
                val tmp = clip(c,"${task.id}.part")
                try {
                    ReminderClip.write(tmp, ::allowed) { sink -> agent.reminderAudio(task.note, sink) }
                    io.execute {
                        if (!allowed() || !tmp.renameTo(clip(c,task.id))) tmp.delete()
                    }
                } catch (_: Exception) {
                    tmp.delete()
                } finally { agent.close() }
            }
        }
    }

    data class Delivery(val stream: DataInputStream?)

    // An open descriptor survives unlink. A duplicate delivery cannot reopen it.
    fun take(c: Context, id: String): Delivery? {
        val task = entries(c).firstOrNull { it.id == id } ?: return null
        val now = System.currentTimeMillis()
        if (task.due > now) { register(c,task); return null }
        val enabled = Skill.REMINDER.enabled(settings(c)) && now - task.due < 3600000
        val input = if (enabled && settings(c).getBoolean(VoiceProfile.ONLINE,false))
            runCatching { DataInputStream(clip(c,id).inputStream()) }.getOrNull() else null
        remove(c,id)
        return if (enabled) Delivery(input) else null
    }
}
