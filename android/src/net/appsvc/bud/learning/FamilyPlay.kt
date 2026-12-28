package net.appsvc.bud.learning

import kotlin.random.Random

/** Adult-facing, one prompt per turn. Keys reuse the existing skill permissions. */
internal object FamilyPlay {
    const val KEY = "learning.family"
    val weights = linkedMapOf("babble" to 5, "vocabulary" to 3, "sounds" to 2)
    val labels = mapOf("babble" to "回应交流", "vocabulary" to "实物探索", "sounds" to "节奏声音")
    data class Card(val skill:String, val title:String, val prompt:String)
    val cards = listOf(
        Card("babble","跟着宝宝说","宝宝发出声音时，轻轻学一声。停下来，看看宝宝怎么接。"),
        Card("babble","你在看什么","顺着宝宝的目光，轻声说出那件东西的名字。等一等。"),
        Card("babble","小手挥一挥","面对宝宝挥挥手，说你好呀。看看宝宝有什么动作。"),
        Card("babble","学个表情","学一学宝宝的笑脸。等宝宝有了新表情，再回应一次。"),
        Card("babble","小手藏哪儿啦","把自己的手放到身后。等一会儿，再伸出来说，在这里。"),
        Card("babble","叫叫小名","轻声叫一遍宝宝的小名。宝宝看过来，就笑一笑。"),
        Card("vocabulary","小球还在吗","用手挡住大软球的一半，停一停。再慢慢露出来。"),
        Card("vocabulary","一推就跑啦","在地垫上轻推一下大软球。球停下后，让宝宝试着碰一碰。"),
        Card("vocabulary","从篮子里拿出来","扶稳敞口浅篮，让大软球露出一半。等宝宝试着拿。"),
        Card("vocabulary","摸一摸","把干净的大软球放在宝宝手边。宝宝摸到时，说，软软的。"),
        Card("sounds","拍拍停停","大人轻轻拍两下自己的手。停一停，看看宝宝的反应。"),
        Card("sounds","听一声，等一等","轻轻哼一声，停下来。宝宝有了声音，就照着宝宝的节奏回应。")
    )

    fun enabled(months:Int, choice:Boolean?, allowed:Set<String>) =
        months in 6..11 && choice != false && allowed.any { it in weights }

    // History contains only completed cards, newest first. No persistent counter without consent.
    fun pick(allowed:Set<String>, recent:List<String>, previous:Card? = null,
             random:Random = Random.Default):Card? {
        val pool = cards.filter { it.skill in allowed && it != previous }
        if (pool.isEmpty()) return null
        val groups = weights.filterKeys { skill -> pool.any { it.skill == skill } }
        val history = recent.mapNotNull { name -> poolByTitle[name] }
            .filter { it.skill in groups }.take(10)
        val total = groups.values.sum()
        val skill = if (history.isEmpty()) {
            var ticket = random.nextInt(total)
            groups.keys.first { ticket -= groups.getValue(it); ticket < 0 }
        } else groups.keys.shuffled(random).maxBy {
            groups.getValue(it) * (history.size + 1) - total * history.count { c -> c.skill == it }
        }
        return pool.filter { it.skill == skill }.shuffled(random)
            .minBy { c -> history.count { it == c } }
    }
    private val poolByTitle = cards.associateBy { it.title }
}
