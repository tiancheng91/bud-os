package net.appsvc.bud.voice

import net.appsvc.bud.Session
import net.appsvc.bud.catalog.selectMusic
import net.appsvc.bud.reminders.Reminders
import org.json.JSONObject

/** Executes validated actions on the main thread. Only the session owns player state. */
internal class DeviceCommands(private val session: Session) {
    private var turn = -1L
    private val handled = mutableSetOf<String>()
    var lastOp = ""
        private set

    fun begin() {
        handled.clear()
        lastOp = ""
    }

    fun dispatch(id: Long, data: JSONObject, sameMedia: Boolean): Unit = with(session) {
        if (!isCurrentTurn(id)) return
        val key = data.optString("command_id")
        if (turn != id) {
            begin()
            turn = id
        }
        if (key.isBlank() || !handled.add(key)) return
        lastOp = data.optString("op")
        when (lastOp) {
            "learn" -> {
                if (!startLearning()) sendReceipt(id, key, "denied")
            }
            "cloud_story" -> {
                if (!startRequestedStory(data.optString("note"))) sendReceipt(id, key, "我们换个内容吧。")
            }
            "reminder_set", "reminder_list", "reminder_cancel", "time_now", "date_now" -> {
                Reminders.command(applicationContext, data, { isCurrentTurn(id) }) { result ->
                    if (isCurrentTurn(id)) sendReceipt(id, key, result)
                }
            }
            else -> {
                val result = if (!sameMedia && lastOp in setOf("pause","resume","next","prev","sleep")) "stale" else media(data)
                if (isCurrentTurn(id)) replyToPlayer(id, key, result)
            }
        }
    }

    private fun media(data: JSONObject): String = with(session) {
        when (lastOp) {
            "search_library", "play_match" -> return selectMusic(songs, data) { hits ->
                play(hits.first(), hits.size, subset = hits)
            }
            "recommend" -> if (!playRecommended()) return "empty"
            "next", "prev" -> {
                if (currentQueue.isEmpty()) return "empty"
                skip(if (lastOp == "next") 1 else -1)
            }
            "resume" -> resume()
            "pause" -> pauseByVoice()
            "repeat" -> repeatCurrent()
            "quieter", "louder" -> return changeVolume("media", if (lastOp == "quieter") "down" else "up")
            "volume" -> return changeVolume(data.optString("target"), data.optString("change"), data.optInt("percent",-1))
            "play_category" -> {
                val category = listOf("kids", "music", "story").indexOf(data.optString("category"))
                if (!access.allows(category)) return "denied"
                val song = songs.firstOrNull { it.category == category } ?: return "empty"
                play(song)
            }
            "sleep" -> sleep()
            else -> return "denied"
        }
        playbackReceipt()
    }

    fun describe(result: String): String {
        if (result.startsWith("volume:")) return "音量 " + result.substringAfter(":") + "%"
        if (result.startsWith("{")) {
            val r = JSONObject(result)
            return when (r.optString("status")) {
                "empty" -> "曲库里还没有找到"
                "ambiguous" -> "有多个匹配，请指定歌手或专辑"
                "matches" -> "找到 " + r.optInt("count") + " 首：" + (r.optJSONArray("items")?.optString(0) ?: "")
                else -> "正在打开本地音频"
            }
        }
        return when (result) {
            "stale" -> "播放已变化"
            "denied" -> "暂时无法调节"
            "empty" -> "曲库里还没有找到"
            "pending" -> "正在打开本地音频"
            "playing" -> "正在播放"
            "stopped" -> if (lastOp == "pause") "已暂停" else "已停止"
            else -> "已停止"
        }
    }
}
