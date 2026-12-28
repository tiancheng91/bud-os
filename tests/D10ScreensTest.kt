import net.appsvc.bud.D10Screens

fun main() {
    for (page in listOf("HOME", "PLAYER", "LIBRARY", "LEARNING")) {
        for (mask in 0 until 512) {
            fun on(bit: Int) = (mask and (1 shl bit)) != 0
            val result = D10Screens.resolve(page, on(0), on(1), on(2), on(3), on(4), on(5), on(6), on(7), on(8))
            check((result == "quiet") == (!on(0) && !on(1) && on(2) && on(3)))
            check((result == "dark") == (!on(0) && !on(1) && on(2) && !on(3)))
            if (on(0)) check(result == "rest")
            else if (on(1)) check(result == "sleep")
            else if (!on(2)) {
                when {
                    on(4) -> check(result == "story")
                    on(5) -> check(result == "lesson")
                    on(6) -> check(result == "narration")
                    !on(7) -> check(result == page)
                    on(8) && page in listOf("HOME", "PLAYER") -> check(result == page)
                    else -> check(result == "chat")
                }
            }
        }
    }
    println("PASS D10 screen priority: 2048 combinations")
}
