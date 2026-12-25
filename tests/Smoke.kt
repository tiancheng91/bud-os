import mobile.*
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

fun main() {
    val events = LinkedBlockingQueue<String>()
    val engine = Mobile.init(java.io.File("config/mock.yaml").readText(), object : Callback {
        override fun onEvent(value: String) { events.add(value) }
        override fun onPCM(id: Long, data: ByteArray) { error("mock should be silent") }
    })
    fun ask(id: Long, question: String): List<String> {
        engine.startTurn(id)
        engine.submitText(id, question)
        val got = mutableListOf<String>()
        while (true) {
            val msg = events.poll(10, TimeUnit.SECONDS) ?: error("timeout")
            if (!msg.contains("\"turn_id\":$id,")) continue
            println(msg)
            got.add(msg)
            if (msg.contains("\"type\":\"command\"")) {
                val key = Regex(""""command_id":"([^"]+)"""").find(msg)!!.groupValues[1]
                engine.submitToolResult(id, key, "ok")
                check(runCatching { engine.submitToolResult(id, key, "ok") }.isFailure)
            }
            if (msg.contains("\"type\":\"done\"") || msg.contains("\"type\":\"error\"")) return got
        }
    }
    try {
        check(ask(1,"月亮为什么弯弯的？").count { it.contains("\"type\":\"text\"") } == 2)
        val tool = ask(2,"测试切歌")
        check(tool.count { it.contains("\"op\":\"next\"") } == 1 && tool.any { it.contains("已收到播放器回执") })
        check(ask(3,"测试异常").last().contains("error"))
        engine.startTurn(4)
        engine.submitText(4,"测试等待")
        Thread.sleep(100)
        engine.cancel(4)
        check(runCatching { engine.submitText(4,"下一首") }.isFailure)
        check(ask(5,"不要换下一首").none { it.contains("command") })
        val music=ask(6,"测试曲库查询")
        check(music.count{it.contains("search_library")} == 1)
        check(music.count{it.contains("play_match")} == 1)
        println("Kotlin JNI PASS")
    } finally { engine.close() }
    kotlin.system.exitProcess(0)
}
