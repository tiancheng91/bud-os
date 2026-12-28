package net.appsvc.bud.learning

import android.content.Context
import android.os.Handler
import android.os.Looper
import java.io.File
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.Executors
import javax.net.ssl.HttpsURLConnection

/** One immutable bank per catalog. All disk and network work is serialized off the UI. */
internal object CourseAudio {
    data class Clip(val file: File, val start: Long, val size: Long)
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private var clips = emptyMap<String, Clip>()
    @Volatile var ready = false
        private set

    fun load(context: Context, text: String, done: (Clip?) -> Unit) {
        val app = context.applicationContext
        worker.execute {
            val clip = runCatching {
                if (!ready) {
                    clips = prepare(app)
                    ready = true
                }
                clips[hex(MessageDigest.getInstance("SHA-256").digest(text.toByteArray()))]
            }.getOrNull()
            main.post { done(clip) }
        }
    }

    private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it) }

    private fun prepare(app: Context): Map<String, Clip> {
        val rows = app.assets.open("voice.idx").bufferedReader().use { it.readLines() }
        val (hash, length, count) = rows.first().split(' ')
        val size = length.toLong()
        require(hash.matches(Regex("[a-f0-9]{64}")) && size > 0 && rows.size == count.toInt()+1)
        val dir = File(app.filesDir, "course-voice").apply { mkdirs() }
        val file = File(dir, "$hash.pack")
        var offset = 0L
        val index = rows.drop(1).associate { row ->
            val (key, start, bytes) = row.split(' ')
            val clip = Clip(file, start.toLong(), bytes.toLong())
            require(clip.start == offset && clip.size in 1..(size-offset))
            offset += clip.size
            key to clip
        }
        check(offset == size && index.size == count.toInt())
        if (!valid(file, size, hash)) {
            val part = File(dir, "pending.tmp")
            val conn = URL("https://cdn.appsvc.net/voice/$hash.pack").openConnection() as HttpsURLConnection
            try {
                conn.instanceFollowRedirects = false
                conn.connectTimeout = 6000
                conn.readTimeout = 12000
                conn.setRequestProperty("Accept-Encoding", "identity")
                check(conn.responseCode == 200)
                conn.inputStream.use { input ->
                    part.outputStream().use { out ->
                        val buf = ByteArray(32768)
                        var total = 0L
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            total += n
                            check(total <= size)
                            out.write(buf, 0, n)
                        }
                        check(total == size)
                    }
                }
                check(valid(part, size, hash) && part.renameTo(file))
            } finally {
                conn.disconnect()
                part.delete()
            }
        }
        dir.listFiles()?.filter { it != file && it.extension == "pack" }?.forEach { it.delete() }
        return index
    }

    private fun valid(file: File, size: Long, hash: String): Boolean {
        if (!file.isFile || file.length() != size) return false
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(32768)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                digest.update(buf, 0, n)
            }
        }
        return hex(digest.digest()) == hash
    }
}
