import net.appsvc.bud.learning.FamilyPlay as F
import kotlin.random.Random

fun main() {
    check(F.cards.size == 12 && F.cards.distinctBy { it.title }.size == 12)
    check(F.cards.all { it.prompt.length in 1..96 && it.skill in F.weights })
    val all = F.weights.keys
    for (m in 0..84) check(F.enabled(m,null,all) == (m in 6..11))
    check(!F.enabled(8,false,all) && !F.enabled(8,true,setOf("english")))
    val rng = Random(123)
    for (mask in 0..7) {
        val keys = all.filterIndexed { i,_ -> mask and (1 shl i) != 0 }.toSet()
        var last:F.Card? = null
        repeat(100) {
            val next = F.pick(keys, emptyList(),last,rng)
            check(if (keys.isEmpty()) next == null else next != null && next.skill in keys && next != last)
            last=next
        }
    }
    val history=mutableListOf<F.Card>()
    repeat(10) { history.add(0,F.pick(all,history.map { it.title },random=rng)!!) }
    check(history.groupingBy { it.skill }.eachCount()==F.weights)
    check(F.pick(all,List(10){"跟着宝宝说"},random=rng)!!.skill!="babble")
    println("FamilyPlay OK")
}
