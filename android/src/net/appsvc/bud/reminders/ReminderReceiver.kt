package net.appsvc.bud.reminders

import android.app.*
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.widget.Toast
import net.appsvc.bud.R
import net.appsvc.bud.voice.Skill
import net.appsvc.bud.voice.VoiceOutput
import net.appsvc.bud.voice.VoiceProfile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors
import kotlin.math.*

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val c = context.applicationContext
        val id = intent.data?.lastPathSegment
        if (id == null) {
            val pending = goAsync()
            Reminders.restore(c) { pending.finish() }
            return
        }
        val play = Intent(c, ReminderPlayback::class.java).setData(intent.data)
        try {
            checkNotNull(if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(play) else c.startService(play))
        } catch (_: RuntimeException) {
            // Some systems disallow background service starts for inexact alarms.
            val pending = goAsync()
            var complete = false
            val release = Runnable { if (!complete) { complete = true; pending.finish() } }
            Reminders.main.postDelayed(release, 7500)
            ReminderPlayback.enqueue(c,id) {
                Reminders.main.removeCallbacks(release)
                release.run()
            }
        }
    }
}

/** Media only, even when the app and microphone are asleep. */
class ReminderPlayback : Service() {
    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val builder = if (Build.VERSION.SDK_INT >= 26) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel("bud","芽芽",NotificationManager.IMPORTANCE_LOW))
            Notification.Builder(this,"bud")
        } else Notification.Builder(this)
        val note = builder.setSmallIcon(R.drawable.ic_music).setContentTitle("芽芽 · 定时提醒")
            .setOngoing(true).setOnlyAlertOnce(true).build()
        // A revoked exemption can also prevent promotion after the start request.
        runCatching { startForeground(8, note) }
        val id = intent?.data?.lastPathSegment
        if (id == null) stopSelf(startId)
        else enqueue(applicationContext, id) { stopSelf(startId) }
        return START_NOT_STICKY
    }

    companion object {
        val player = Executors.newSingleThreadExecutor()
        fun enqueue(c: Context, id: String, done: () -> Unit) {
            val lock = c.getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "BudOS:reminder")
            lock.setReferenceCounted(false)
            lock.acquire(30_000)
            Reminders.io.execute {
                val delivery = runCatching { Reminders.take(c,id) }.getOrNull()
                fun finish() {
                    if (lock.isHeld) runCatching { lock.release() }
                    Reminders.main.post(done)
                }
                if (delivery == null) finish()
                else player.execute {
                    val output = VoiceOutput()
                    fun renew() = lock.acquire(30_000)
                    try {
                        renew()
                        val prefs = c.getSharedPreferences("bud",0)
                        delivery.stream.use { input ->
                            if (!Skill.REMINDER.enabled(prefs)) return@use
                            output.start(1,1f)
                            Reminders.main.post {
                                Reminders.signal(true, output::stop)
                                Toast.makeText(c,"时间到啦",Toast.LENGTH_LONG).show()
                            }
                            output.write(1,chime())
                            if (input != null) ReminderClip.read(input) { pcm ->
                                check(Skill.REMINDER.enabled(prefs) && prefs.getBoolean(VoiceProfile.ONLINE,false))
                                renew()
                                output.write(1,pcm)
                            }
                            SystemClock.sleep(output.finish(1))
                        }
                    } catch (_: Exception) {
                        // A disabled skill, damaged file or unavailable audio route ends playback.
                    } finally {
                        output.stop()
                        Reminders.main.post { Reminders.signal(false) }
                        finish()
                    }
                }
            }
        }

        // One soft pulse with a rounded onset, a decay to zero and 450 ms of silence.
        fun chime(): ByteArray {
            val pcm = ByteBuffer.allocate(2 * 19200).order(ByteOrder.LITTLE_ENDIAN)
            for (i in 0 until 8400) {
                val t = i / 24000.0
                val envelope = min(1.0,t / .025) * exp(-9*t) * min(1.0,(.35-t)/.04)
                pcm.putShort((sin(2*PI*620*t)*envelope*5400).toInt().toShort())
            }
            return pcm.array()
        }
    }
}
