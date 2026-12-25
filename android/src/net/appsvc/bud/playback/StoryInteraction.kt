package net.appsvc.bud.playback

import net.appsvc.bud.R
import net.appsvc.bud.catalog.Song

import android.content.Context
import android.media.MediaPlayer
import android.os.Handler

/** One local prompt, one optional acknowledgement. No generated story claims or network. */
class StoryInteraction(
    private val context: Context,
    private val handler: Handler,
    story: Song,
    private val gain: () -> Float,
    private val ready: () -> Unit,
    private val next: () -> Unit
) {
    var question = story.question.takeIf { it in storyClips } ?: "我们一起拍拍小手，好吗？"
        private set
    private val clip = storyClips.getValue(question)
    var waiting = false
        private set
    private var closed = false
    private var audio: MediaPlayer? = null
    private val timeout = Runnable { if (!closed) next() }

    fun start() {
        speak(clip) {
            waiting = true
            handler.postDelayed(timeout, 10000)
            ready()
        }
    }

    fun respond() {
        if (closed || !waiting) return
        waiting = false
        handler.removeCallbacks(timeout)
        question = "谢谢你，和我一起玩。"
        speak(R.raw.story_reply, next)
    }

    fun close() {
        closed = true
        waiting = false
        handler.removeCallbacks(timeout)
        audio?.release()
        audio = null
    }

    fun volume() {
        val value = gain()
        audio?.setVolume(value,value)
    }

    private fun speak(resource: Int, done: () -> Unit) {
        val player = MediaPlayer()
        audio = player
        fun finish() {
            if (closed || audio !== player) return
            handler.removeCallbacks(timeout)
            audio = null
            player.release()
            done()
        }
        // Guard a decoder which neither succeeds nor reports an error.
        handler.postDelayed(timeout, 10000)
        player.setOnErrorListener { _,_,_ -> finish(); true }
        player.setOnCompletionListener { finish() }
        player.setOnPreparedListener {
            if (!closed && audio === it) {
                volume()
                runCatching { it.start() }.onFailure { finish() }
            }
        }
        runCatching {
            context.resources.openRawResourceFd(resource).use { fd ->
                player.setDataSource(fd.fileDescriptor,fd.startOffset,fd.length)
            }
            player.prepareAsync()
        }.onFailure { finish() }
    }
}
