package net.appsvc.bud.reminders

import mobile.ReminderSink
import net.appsvc.bud.parent.DeviceCipher
import java.io.*

// Only a finished file is published. Decrypt one block at a time on small devices.
internal object ReminderClip {
    private const val BLOCK = 96_000
    private val cipher = DeviceCipher("net.appsvc.bud.reminderAudio.v1")

    fun write(file: File, allowed: () -> Boolean, synthesize: (ReminderSink) -> Unit) {
        val buffer = ByteArray(BLOCK)
        var used = 0
        try {
            DataOutputStream(file.outputStream()).use { out ->
                fun flushBlock() {
                    if (used == 0) return
                    val bytes = if (used == BLOCK) buffer else buffer.copyOf(used)
                    val sealed = try { cipher.seal(bytes) } finally { bytes.fill(0) }
                    out.writeInt(sealed.size)
                    out.write(sealed)
                    used = 0
                }
                synthesize(object: ReminderSink {
                    override fun appendAudio(pcm: ByteArray): Boolean = runCatching {
                        check(allowed())
                        var offset = 0
                        while (offset < pcm.size) {
                            val n = minOf(pcm.size - offset, BLOCK - used)
                            pcm.copyInto(buffer, used, offset, offset+n)
                            used += n
                            offset += n
                            if (used == BLOCK) flushBlock()
                        }
                        true
                    }.getOrDefault(false)
                })
                flushBlock()
                out.writeInt(0)
            }
        } finally { buffer.fill(0) }
    }

    fun read(input: DataInputStream, emit: (ByteArray) -> Unit) {
        while (true) {
            val size = input.readInt()
            if (size == 0) return
            require(size in 29..(BLOCK+28))
            val pcm = cipher.open(ByteArray(size).also { input.readFully(it) })
            try { emit(pcm) } finally { pcm.fill(0) }
        }
    }
}
