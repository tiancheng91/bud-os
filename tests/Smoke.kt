import mobile.*
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

fun main() {
    val directory = java.nio.file.Files.createTempDirectory("bud-lesson").toFile()
    try {
        val journal = directory.resolve("growth.db").absolutePath
        val lessons = Mobile.planLessons(journal, """{"months":8,"enabled":["sounds"],"topic":"duck","minutes":5,"today":100}""")
        check("小鸭在唱歌" in lessons && !java.io.File(journal).exists())
        Mobile.recordLesson(journal, """{"day":100,"topic":"duck","skill":"sounds","line":"小鸭在唱歌。嘎嘎，嘎嘎。","manual":true}""")
        check("小鸭在唱歌" in Mobile.recentLessons(journal,101))
        Mobile.clearLessons(journal)
        check(Mobile.recentLessons(journal,101)=="[]")
    } finally { directory.deleteRecursively() }
    val plan = Mobile.planReminder("""{"op":"reminder_set","at":"today/09:00","note":"喝水"}""",
        "[]", "Asia/Shanghai", 28800L, 0L)
    check(plan.contains("\"due\":3600000")) { plan }
    val events = LinkedBlockingQueue<String>()
    val engine = Mobile.init(java.io.File("config/mock.yaml").readText(), object : Callback {
        override fun onEvent(value: String) { events.add(value) }
        override fun onPCM(id: Long, data: ByteArray) { error("mock should be silent") }
    })
    check(Mobile.validStoryTopic("小鸭坐火车") && !Mobile.validStoryTopic("123456789"))
    val turns = java.util.concurrent.atomic.AtomicLong()
    engine.setUsageSink(object : UsageSink {
        override fun onUsage(kind:String, units:Long, cached:Long, output:Long) {
            if (kind == "turn") turns.addAndGet(units)
        }
    })
    fun ask(id: Long, question: String, receipt:String="ok"): List<String> {
        if(receipt=="ok")engine.startTurn(id)
        else engine.startVoiceTurn(id,System.getProperty("java.io.tmpdir"))
        engine.submitText(id, question)
        val got = mutableListOf<String>()
        while (true) {
            val msg = events.poll(10, TimeUnit.SECONDS) ?: error("timeout")
            if (!msg.contains("\"turn_id\":$id,")) continue
            println(msg)
            got.add(msg)
            if (msg.contains("\"type\":\"command\"")) {
                val key = Regex(""""command_id":"([^"]+)"""").find(msg)!!.groupValues[1]
                engine.submitToolResult(id, key, receipt)
                check(runCatching { engine.submitToolResult(id, key, "ok") }.isFailure)
            }
            if (msg.contains("\"type\":\"done\"") || msg.contains("\"type\":\"error\"")) return got
        }
    }
    try {
        check(ask(1,"月亮为什么弯弯的？").count { it.contains("\"type\":\"text\"") } == 2)
        check(turns.get() == 1L)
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
        val play=ask(7,"你好芽芽，放儿歌。","ready")
        check(play.single{it.contains("\"type\":\"brief\"")}.contains("好呀。"))
        check(play.none{it.contains("\"type\":\"text\"")})
        for(eventsForCommand in listOf(ask(8,"换一首。","pending"))){
            check(eventsForCommand.count{it.contains("\"type\":\"command\"")}==1)
            check(eventsForCommand.none{it.contains("\"type\":\"brief\"") || it.contains("\"type\":\"text\"")})
        }
        val volume=ask(9,"声音小一点。","volume:30")
        check(volume.single{it.contains("\"type\":\"brief\"")}.contains("已调到 30%。"))
        check(Mobile.replyCount()==11 && Mobile.replyText(0,true)=="在呀！")
        println("Kotlin JNI PASS")
    } finally { engine.close() }
    kotlin.system.exitProcess(0)
}
